import { connect } from 'cloudflare:sockets';
import { openCipherChannel, parseChannelConfig } from './encryption.js';
import { openPacketChannel, withPadding, XHTTP_EXTRA } from './xhttp.js';

const DEFAULT_ID = '00000000-0000-4000-8000-000000000000';
const DEFAULT_UPSTREAM_NODES = [
  'ProxyIP.SG.CMLiussss.net:443',
  'ProxyIP.HK.CMLiussss.net:443',
];
const FALLBACK_PATH = '/download';
const FALLBACK_SITE = 'https://www.wikipedia.org/';
const BUFFER_CAP = 16 * 1024;
// Duration is billed per active object, so all XHTTP sessions share one.
const SESSION_HUB = 'hub';
// Finished session IDs remembered so that a late upload cannot reopen one.
const MAX_CLOSED_IDS = 1000;
const STATE_OPEN = 1;
const DECODER = new TextDecoder();

let cachedIdRaw = '';
let cachedIdBytes = null;

const RESERVED_RANGES = [
  [0x01010101, 0xffffffff],
  [0x01000001, 0xffffffff],
  [0x6715f400, 0xfffffc00],
  [0x6716c800, 0xfffffc00],
  [0x671f0400, 0xfffffc00],
  [0x68100000, 0xfff00000],
  [0x6ca2c000, 0xffffc000],
  [0x83004800, 0xfffffc00],
  [0x8d654000, 0xffffc000],
  [0xa29e0000, 0xfffe0000],
  [0xac400000, 0xfff80000],
  [0xbc726000, 0xfffff000],
  [0xbe5df000, 0xfffff000],
  [0xc5eaf000, 0xfffffc00],
  [0xc6298000, 0xffff8000],
];

const RESERVED_DOMAINS = new Set([
  'one.one.one.one',
  'cloudflare-dns.com',
  '1dot1dot1dot1.cloudflare-dns.com',
  'dns.cloudflare.com',
]);

export default {
  async fetch(request, env) {
    const rawId = String((env && env.APP_KEY) || DEFAULT_ID).trim();
    if (rawId !== cachedIdRaw || !cachedIdBytes) {
      cachedIdRaw = rawId;
      cachedIdBytes = parseUuidBytes(rawId);
    }

    const upgrade = request.headers.get('Upgrade');
    const isWs = !!upgrade && upgrade.toLowerCase() === 'websocket';
    const url = new URL(request.url);

    // The relay path without its query part and trailing slash.
    const baseRoute = stripTrailingSlash(readRoute(env).split('?')[0]);
    const currentRoute = stripTrailingSlash(tryDecode(url.pathname));

    // XHTTP packet-up: GET <route>/<session> downloads, POST <route>/<session>/<seq> uploads.
    const packet = !isWs && parsePacketRoute(request.method, currentRoute, baseRoute);
    if (packet) {
      const stub = env.SESSIONS.get(env.SESSIONS.idFromName(SESSION_HUB));
      return stub.fetch(request);
    }

    if (!isWs || currentRoute !== baseRoute) {
      if (!isWs && request.method === 'GET') {
        if (url.pathname === `/sub/${rawId}`) {
          return formatManifest(url, env, rawId);
        }
        if (currentRoute === `${baseRoute}/_test/${rawId}`) {
          return new Response('OK', {
            headers: { 'Content-Type': 'text/plain', 'Cache-Control': 'no-store' },
          });
        }
      }
      return forwardStaticSite(request, url, env);
    }

    const [clientEnd, endpoint] = Object.values(new WebSocketPair());
    endpoint.accept();
    relay(endpoint, request, env, cachedIdBytes, request.headers.get('sec-websocket-protocol') || '');
    return new Response(null, { status: 101, webSocket: clientEnd });
  },
};

// All XHTTP sessions: each TCP socket lives here, so every request of a session must reach it.
export class Session {
  constructor(state, env) {
    this.env = env;
    this.channels = new Map();
    this.closed = new Set();
  }

  async fetch(request) {
    const env = this.env;
    const baseRoute = stripTrailingSlash(readRoute(env).split('?')[0]);
    const path = stripTrailingSlash(tryDecode(new URL(request.url).pathname));
    const packet = parsePacketRoute(request.method, path, baseRoute);
    if (!packet) return new Response(null, { status: 404 });

    const id = packet.session;
    let channel = this.channels.get(id);
    if (!channel) {
      if (this.closed.has(id)) return new Response(null, { status: 410 });
      channel = openPacketChannel();
      this.channels.set(id, channel);
      channel.addEventListener('close', () => this.forget(id));
      const rawId = String(env.APP_KEY || DEFAULT_ID).trim();
      relay(channel, request, env, parseUuidBytes(rawId), '');
    }

    if (packet.seq === null) return withPadding(channel.attach());
    const data = new Uint8Array(await request.arrayBuffer());
    const accepted = await channel.push(packet.seq, data);
    return withPadding(new Response(null, { status: accepted ? 200 : 410 }));
  }

  forget(id) {
    this.channels.delete(id);
    this.closed.add(id);
    // A Set iterates in insertion order, so the first entry is the oldest.
    if (this.closed.size > MAX_CLOSED_IDS) this.closed.delete(this.closed.values().next().value);
  }
}

function parsePacketRoute(method, path, baseRoute) {
  if (!path.startsWith(`${baseRoute}/`)) return null;
  const parts = path.slice(baseRoute.length + 1).split('/');
  // Xray session IDs are UUIDs by default.
  if (!/^[0-9a-fA-F-]{32,36}$/.test(parts[0])) return null;
  if (method === 'GET' && parts.length === 1) return { session: parts[0], seq: null };
  if (method === 'POST' && parts.length === 2 && /^\d{1,15}$/.test(parts[1])) {
    return { session: parts[0], seq: Number(parts[1]) };
  }
  return null;
}

function relay(endpoint, request, env, key, earlyHeader) {
  const nodes = gatherUpstreamNodes(request.url, env && env.BACKUP_HOSTS);
  const cipherCfg =
    env && env.SERVER_SECRET && env.SERVER_SECRET !== 'none'
      ? parseChannelConfig(env.SERVER_SECRET)
      : null;
  if (cipherCfg) {
    endpoint = openCipherChannel(endpoint, cipherCfg, decodeB64Url(earlyHeader));
    earlyHeader = '';
  }
  startBridge(endpoint, key, nodes, earlyHeader);
}

function readRoute(env) {
  const raw = String((env && env.RELAY_PATH) || '').trim() || FALLBACK_PATH;
  return raw.startsWith('/') ? raw : `/${raw}`;
}

function stripTrailingSlash(path) {
  return path.replace(/\/+$/, '');
}

function tryDecode(text) {
  try {
    return decodeURIComponent(text);
  } catch (_) {
    return text;
  }
}

// Anything that is not the relay gets the same page of an ordinary website, fetched here.
async function forwardStaticSite(request, url, env) {
  let dest;
  try {
    dest = new URL((env && env.MASQUERADE) || FALLBACK_SITE);
  } catch (_) {
    dest = new URL(FALLBACK_SITE);
  }
  dest.pathname = stripTrailingSlash(dest.pathname) + url.pathname;
  dest.search = url.search;

  // Only browsing headers are passed on: no cookies, credentials or client IP.
  const fwdHeaders = new Headers();
  for (const name of ['accept', 'accept-language', 'user-agent']) {
    const val = request.headers.get(name);
    if (val) fwdHeaders.set(name, val);
  }
  try {
    const res = await fetch(dest, {
      method: request.method === 'HEAD' ? 'HEAD' : 'GET',
      headers: fwdHeaders,
      redirect: 'follow',
    });
    const out = new Response(res.body, res);
    out.headers.delete('set-cookie');
    return out;
  } catch (_) {
    return new Response('Bad Gateway', { status: 502 });
  }
}

function formatManifest(url, env, rawId) {
  const host = url.hostname;
  const q = url.searchParams;
  const clean = (v) => String(v || '').replace(/[^A-Za-z0-9.:\-\[\]]/g, '');
  const addr = clean(q.get('address')) || host;
  const alt = clean(q.get('spoof'));
  const route = readRoute(env);
  const xhttpFirst = q.get('type') === 'xhttp';
  const isIp = addr.includes(':') || /^\d{1,3}(\.\d{1,3}){3}$/.test(addr);
  const useAlt = alt !== '' && alt.toLowerCase() !== host.toLowerCase();
  const proto = [118, 108, 101, 115, 115].map((c) => String.fromCharCode(c)).join('');
  const encParam = (env && env.CLIENT_PARAM) || 'none';

  const label = String(q.get('name') || '').trim().slice(0, 64);
  const title = (suffix, fallback) => (label ? encodeURIComponent(`${label} ${suffix}`) : fallback);

  // Hybrid subscription: one node per transport, the requested one first.
  const node = (transport, name) =>
    `${proto}://${rawId}@${useAlt && !isIp ? alt : addr}:443` +
    `?encryption=${encParam}&security=tls&sni=${encodeURIComponent(host)}` +
    `&fp=chrome&${transport}` +
    `&host=${encodeURIComponent(host)}&path=${encodeURIComponent(route)}` +
    (useAlt
      ? `&spoof=${encodeURIComponent(alt)}&spoofMethod=${encodeURIComponent(q.get('method') || 'decoy222')}`
      : '') +
    `#${name}`;

  const links = [
    node('type=ws', title('WS', 'Edge-WS')),
    node(
      `type=xhttp&mode=packet-up&alpn=h2&extra=${encodeURIComponent(JSON.stringify(XHTTP_EXTRA))}`,
      title('XHTTP', 'Edge-XHTTP')
    ),
  ];
  if (xhttpFirst) links.reverse();

  // Base64 of the link list, the usual subscription format. Every link is ASCII.
  return new Response(btoa(links.join('\n') + '\n'), {
    status: 200,
    headers: {
      'Content-Type': 'text/plain; charset=utf-8',
      'Cache-Control': 'no-store',
    },
  });
}

function parseUuidBytes(raw) {
  const hex = raw.replace(/-/g, '').toLowerCase();
  const out = new Uint8Array(16);
  if (hex.length !== 32) return out;
  for (let i = 0; i < 16; i++) {
    out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}

function isReservedTarget(target) {
  const name = target.toLowerCase();
  if (RESERVED_DOMAINS.has(name)) return true;
  const parts = name.split('.');
  if (parts.length !== 4) return false;

  let ip = 0;
  for (let i = 0; i < 4; i++) {
    const n = Number(parts[i]);
    if (!Number.isInteger(n) || n < 0 || n > 255) return false;
    ip = ((ip << 8) | n) >>> 0;
  }

  for (let i = 0; i < RESERVED_RANGES.length; i++) {
    const [net, mask] = RESERVED_RANGES[i];
    if ((ip & mask) >>> 0 === net) return true;
  }
  return false;
}

function gatherUpstreamNodes(reqUrl, envNodes) {
  const list = [];
  const add = (raw) => {
    String(raw || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean)
      .forEach((entry) => {
        if (!list.includes(entry)) list.push(entry);
      });
  };

  try {
    const parsed = new URL(reqUrl);
    const viaQ = parsed.searchParams.get('via');
    if (viaQ) add(viaQ);
    const viaP = parsed.pathname.match(/\/via=([^/]+)/i);
    if (viaP && viaP[1]) add(decodeURIComponent(viaP[1]));
  } catch (_) {}

  if (envNodes) add(envNodes);
  DEFAULT_UPSTREAM_NODES.forEach(add);
  return list;
}

function parseHostPort(spec, fallbackPort) {
  const text = String(spec || '').trim();
  if (!text) return null;

  if (text.startsWith('[')) {
    const closeIdx = text.indexOf(']');
    if (closeIdx === -1) return null;
    const host = text.slice(1, closeIdx);
    const rest = text.slice(closeIdx + 1);
    const port = rest.startsWith(':') ? parseInt(rest.slice(1), 10) : fallbackPort;
    return host ? { hostname: host, port: port > 0 ? port : fallbackPort } : null;
  }

  const colonIdx = text.lastIndexOf(':');
  if (colonIdx !== -1) {
    const port = parseInt(text.slice(colonIdx + 1), 10);
    if (port > 0 && port <= 65535) {
      return { hostname: text.slice(0, colonIdx), port };
    }
  }
  return { hostname: text, port: fallbackPort };
}

function decodeB64Url(input) {
  if (!input) return null;
  try {
    const std = input.replace(/-/g, '+').replace(/_/g, '/');
    const raw = atob(std);
    const bytes = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
    return bytes;
  } catch (_) {
    return null;
  }
}

function quietCloseSocket(sock) {
  try {
    if (sock.readyState === STATE_OPEN) sock.close();
  } catch (_) {}
}

function quietCloseTcp(tcp) {
  try {
    tcp?.close();
  } catch (_) {}
}

function makeInboundStream(sock, earlyHeader) {
  let stopped = false;
  let resume = null;
  return new ReadableStream({
    start(ctrl) {
      sock.addEventListener('message', (ev) => {
        if (stopped) return;
        const payload = ev.data;
        ctrl.enqueue(payload instanceof Uint8Array ? payload : new Uint8Array(payload));
        if (sock.pausable && ctrl.desiredSize <= 0) {
          return new Promise((r) => (resume = r));
        }
      });
      sock.addEventListener('close', () => {
        resume?.();
        if (stopped) return;
        stopped = true;
        try {
          ctrl.close();
        } catch (_) {}
      });
      sock.addEventListener('error', (err) => {
        if (stopped) return;
        stopped = true;
        try {
          ctrl.error(err);
        } catch (_) {}
      });

      const seed = decodeB64Url(earlyHeader);
      if (seed && seed.byteLength > 0) {
        ctrl.enqueue(seed);
      }
    },
    pull() {
      resume?.();
    },
    cancel() {
      stopped = true;
      resume?.();
      quietCloseSocket(sock);
    },
  });
}

function startBridge(sock, expectedKey, nodes, earlyHeader) {
  const remote = { tcp: null, writer: null };
  let kind = null;
  let protoVer = 0;
  let headerSent = false;
  let receivedData = false;
  let nodeIdx = 0;
  let backlog = [];
  let backlogBytes = 0;
  let dnsTail = null;
  let header = null;
  let done = false;

  const clearBacklog = () => {
    backlog = [];
    backlogBytes = 0;
  };

  const bufferChunk = (chunk) => {
    if (receivedData || !chunk || chunk.byteLength === 0) return;
    if (backlogBytes + chunk.byteLength > BUFFER_CAP) {
      clearBacklog();
      return;
    }
    backlog.push(chunk);
    backlogBytes += chunk.byteLength;
  };

  const shutdown = () => {
    if (done) return;
    done = true;
    clearBacklog();
    dnsTail = null;
    try {
      remote.writer?.releaseLock();
    } catch (_) {}
    remote.writer = null;
    quietCloseTcp(remote.tcp);
    remote.tcp = null;
    quietCloseSocket(sock);
  };

  const writeClient = (chunk) => {
    if (headerSent) return sock.send(chunk);
    if (done || sock.readyState !== STATE_OPEN) {
      throw new Error('socket closed');
    }
    const packet = new Uint8Array(2 + chunk.byteLength);
    packet[0] = protoVer;
    packet[1] = 0;
    packet.set(chunk, 2);
    const result = sock.send(packet);
    headerSent = true;
    return result;
  };

  const drainRemote = async (tcp, destHost, destPort) => {
    let sawByte = false;
    try {
      await tcp.readable.pipeTo(
        new WritableStream({
          write(chunk) {
            if (sawByte) return sock.send(chunk);
            if (chunk && chunk.byteLength > 0) {
              sawByte = true;
              receivedData = true;
              clearBacklog();
              return writeClient(chunk);
            }
          },
          close() {
            if (!sawByte && !done && nodeIdx < nodes.length) return;
            shutdown();
          },
          abort() {
            if (!sawByte && !done && nodeIdx < nodes.length) return;
            shutdown();
          },
        })
      );
    } catch (_) {}

    if (!done && !sawByte && !receivedData && nodeIdx < nodes.length) {
      try {
        remote.writer?.releaseLock();
      } catch (_) {}
      remote.writer = null;
      quietCloseTcp(tcp);
      remote.tcp = null;
      await openUpstream(destHost, destPort, true);
      return;
    }

    shutdown();
  };

  const openUpstream = async (destHost, destPort, useAltNode) => {
    if (done || sock.readyState !== STATE_OPEN) return;

    let host = destHost;
    let port = destPort;
    if (useAltNode) {
      while (nodeIdx < nodes.length) {
        const parsed = parseHostPort(nodes[nodeIdx++], destPort);
        if (parsed) {
          host = parsed.hostname;
          port = parsed.port;
          break;
        }
      }
      if (host === destHost && port === destPort) {
        shutdown();
        return;
      }
    }

    let tcp;
    try {
      tcp = connect({ hostname: host, port });
      const writer = tcp.writable.getWriter();

      // Queue the buffered bytes and publish the writer without awaiting in between. Writes keep
      // their call order, and chunks arriving while the socket opens go straight to the writer
      // instead of overflowing the retry buffer and being dropped.
      const pending = backlog.map((chunk) => writer.write(chunk));
      if (done) {
        try {
          writer.releaseLock();
        } catch (_) {}
        quietCloseTcp(tcp);
        return;
      }
      remote.tcp = tcp;
      remote.writer = writer;
      await Promise.all(pending);
    } catch (_) {
      try {
        remote.writer?.releaseLock();
      } catch (_) {}
      remote.writer = null;
      quietCloseTcp(tcp);
      remote.tcp = null;
      if (!receivedData && nodeIdx < nodes.length) {
        await openUpstream(destHost, destPort, true);
        return;
      }
      shutdown();
      return;
    }

    await drainRemote(tcp, destHost, destPort);
  };

  const handleLookup = async (chunk) => {
    let combined;
    if (dnsTail && dnsTail.byteLength > 0) {
      combined = new Uint8Array(dnsTail.byteLength + chunk.byteLength);
      combined.set(dnsTail, 0);
      combined.set(chunk, dnsTail.byteLength);
    } else {
      combined = chunk;
    }

    let offset = 0;
    while (offset + 2 <= combined.byteLength) {
      const len = (combined[offset] << 8) | combined[offset + 1];
      if (offset + 2 + len > combined.byteLength) break;
      const query = combined.subarray(offset + 2, offset + 2 + len);
      offset += 2 + len;

      try {
        const res = await fetch('https://1.1.1.1/dns-query', {
          method: 'POST',
          headers: { 'content-type': 'application/dns-message' },
          body: query,
        });
        if (!res.ok || done) continue;
        const reply = new Uint8Array(await res.arrayBuffer());
        const frame = new Uint8Array(2 + reply.byteLength);
        frame[0] = (reply.byteLength >>> 8) & 0xff;
        frame[1] = reply.byteLength & 0xff;
        frame.set(reply, 2);
        writeClient(frame);
      } catch (_) {}
    }

    dnsTail = offset < combined.byteLength ? combined.slice(offset) : null;
  };

  const inStream = makeInboundStream(sock, earlyHeader);
  inStream
    .pipeTo(
      new WritableStream({
        async write(chunk) {
          if (done) return;

          if (kind === 'lookup') {
            await handleLookup(chunk);
            return;
          }

          if (kind === 'data') {
            if (!receivedData) bufferChunk(chunk);
            const writer = remote.writer;
            if (writer) {
              try {
                await writer.write(chunk);
              } catch (_) {
                if (receivedData) shutdown();
              }
            }
            return;
          }

          // A stream transport may split the request header over several chunks.
          if (header) {
            const joined = new Uint8Array(header.byteLength + chunk.byteLength);
            joined.set(header, 0);
            joined.set(chunk, header.byteLength);
            chunk = joined;
          }
          const meta = readFrameMeta(chunk, expectedKey);
          if (meta === undefined) {
            header = chunk;
            return;
          }
          header = null;
          if (!meta) {
            shutdown();
            return;
          }
          protoVer = meta.version;

          if (meta.op === 2) {
            if (meta.port !== 53) {
              shutdown();
              return;
            }
            kind = 'lookup';
            if (meta.body.byteLength > 0) await handleLookup(meta.body);
            return;
          }

          kind = 'data';
          if (meta.body.byteLength > 0) bufferChunk(meta.body);
          openUpstream(meta.host, meta.port, isReservedTarget(meta.host));
        },
        close() {
          shutdown();
        },
        abort() {
          shutdown();
        },
      })
    )
    .catch(() => shutdown());
}

// Returns undefined while the header is incomplete and null when it is not acceptable.
function readFrameMeta(buf, expectedKey) {
  const version = buf[0];
  for (let i = 0; i < 16 && 1 + i < buf.byteLength; i++) {
    if (buf[1 + i] !== expectedKey[i]) return null;
  }

  if (buf.byteLength < 18) return undefined;
  const extLen = buf[17];
  let pos = 18 + extLen;
  if (pos + 4 > buf.byteLength) return undefined;

  const op = buf[pos++];
  if (op !== 1 && op !== 2) return null;

  const port = (buf[pos] << 8) | buf[pos + 1];
  pos += 2;

  const addrKind = buf[pos++];
  let host = '';
  if (addrKind === 1) {
    if (pos + 4 > buf.byteLength) return undefined;
    host = `${buf[pos]}.${buf[pos + 1]}.${buf[pos + 2]}.${buf[pos + 3]}`;
    pos += 4;
  } else if (addrKind === 2) {
    if (pos >= buf.byteLength) return undefined;
    const len = buf[pos++];
    if (pos + len > buf.byteLength) return undefined;
    host = DECODER.decode(buf.subarray(pos, pos + len));
    pos += len;
  } else if (addrKind === 3) {
    if (pos + 16 > buf.byteLength) return undefined;
    const segs = new Array(8);
    for (let i = 0; i < 8; i++) {
      segs[i] = ((buf[pos + i * 2] << 8) | buf[pos + i * 2 + 1]).toString(16);
    }
    host = segs.join(':');
    pos += 16;
  } else {
    return null;
  }

  return { version, op, host, port, body: buf.subarray(pos) };
}

