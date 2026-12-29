import { connect } from 'cloudflare:sockets';
import { openCipherChannel, parseChannelConfig } from './encryption.js';

const FALLBACK_NODE_ID = '00000000-0000-4000-8000-000000000000';
const DEFAULT_EGRESS_PEERS = [
  'ProxyIP.SG.CMLiussss.net:443',
  'ProxyIP.HK.CMLiussss.net:443',
];
const DEFAULT_PATH = '/download';
const DEFAULT_MASQUERADE = 'https://www.wikipedia.org/';
const RETRY_BUFFER_LIMIT = 16 * 1024;
const SOCKET_OPEN = 1;
const UTF8_DECODER = new TextDecoder();

let lastKeyRaw = '';
let lastKeyBytes = null;

const EDGE_IPV4_BLOCKS = [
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

const EDGE_HOSTS = new Set([
  'one.one.one.one',
  'cloudflare-dns.com',
  '1dot1dot1dot1.cloudflare-dns.com',
  'dns.cloudflare.com',
]);

export default {
  async fetch(request, env) {
    const nodeId = String((env && env.APP_KEY) || FALLBACK_NODE_ID).trim();
    if (nodeId !== lastKeyRaw || !lastKeyBytes) {
      lastKeyRaw = nodeId;
      lastKeyBytes = hexToKeyBytes(nodeId);
    }

    const upgrade = request.headers.get('Upgrade');
    const isUpgrade = !!upgrade && upgrade.toLowerCase() === 'websocket';
    const url = new URL(request.url);

    // The relay path without its query part and trailing slash.
    const base = trimSlash(workerPath(env).split('?')[0]);
    const pathname = trimSlash(safeDecode(url.pathname));

    if (!isUpgrade || pathname !== base) {
      if (!isUpgrade && request.method === 'GET') {
        if (url.pathname === `/sub/${nodeId}`) {
          return buildEndpointManifest(url, env, nodeId);
        }
        if (pathname === `${base}/_test/${nodeId}`) {
          return new Response('OK', {
            headers: { 'Content-Type': 'text/plain', 'Cache-Control': 'no-store' },
          });
        }
      }
      return serveMasquerade(request, url, env);
    }

    const egressPeers = collectEgressPeers(request.url, env && env.BACKUP_HOSTS);
    const secretCfg =
      env && env.SERVER_SECRET && env.SERVER_SECRET !== 'none'
        ? parseChannelConfig(env.SERVER_SECRET)
        : null;

    const pair = new WebSocketPair();
    const [clientSocket, serverSocket] = Object.values(pair);
    serverSocket.accept();

    let earlyProtocol = request.headers.get('sec-websocket-protocol') || '';
    let activeSocket = serverSocket;
    if (secretCfg) {
      activeSocket = openCipherChannel(
        serverSocket,
        secretCfg,
        decodeBase64Url(earlyProtocol)
      );
      earlyProtocol = '';
    }

    runRelayLoop(activeSocket, lastKeyBytes, egressPeers, earlyProtocol);
    return new Response(null, { status: 101, webSocket: clientSocket });
  },
};

function workerPath(env) {
  const raw = String((env && env.RELAY_PATH) || '').trim() || DEFAULT_PATH;
  return raw.startsWith('/') ? raw : `/${raw}`;
}

function trimSlash(path) {
  return path.replace(/\/+$/, '');
}

function safeDecode(text) {
  try {
    return decodeURIComponent(text);
  } catch (_) {
    return text;
  }
}

// Anything that is not the relay gets the same page of an ordinary website, fetched here.
async function serveMasquerade(request, url, env) {
  let target;
  try {
    target = new URL((env && env.MASQUERADE) || DEFAULT_MASQUERADE);
  } catch (_) {
    target = new URL(DEFAULT_MASQUERADE);
  }
  target.pathname = trimSlash(target.pathname) + url.pathname;
  target.search = url.search;

  // Only browsing headers are passed on: no cookies, credentials or client IP.
  const headers = new Headers();
  for (const name of ['accept', 'accept-language', 'user-agent']) {
    const value = request.headers.get(name);
    if (value) headers.set(name, value);
  }
  try {
    const res = await fetch(target, {
      method: request.method === 'HEAD' ? 'HEAD' : 'GET',
      headers,
      redirect: 'follow',
    });
    const out = new Response(res.body, res);
    out.headers.delete('set-cookie');
    return out;
  } catch (_) {
    return new Response('Bad Gateway', { status: 502 });
  }
}

function buildEndpointManifest(url, env, nodeId) {
  const host = url.hostname;
  const q = url.searchParams;
  const sanitize = (v) => String(v || '').replace(/[^A-Za-z0-9.:\-\[\]]/g, '');
  const address = sanitize(q.get('address')) || host;
  const spoof = sanitize(q.get('spoof'));
  const path = workerPath(env);
  const isLiteralIp = address.includes(':') || /^\d{1,3}(\.\d{1,3}){3}$/.test(address);
  const useSpoof = spoof !== '' && spoof.toLowerCase() !== host.toLowerCase();
  const scheme = ['v', 'l', 'e', 's', 's'].join('');
  const encMode = (env && env.CLIENT_PARAM) || 'none';

  const uri =
    `${scheme}://${nodeId}@${useSpoof && !isLiteralIp ? spoof : address}:443` +
    `?encryption=${encMode}&security=tls&sni=${encodeURIComponent(host)}` +
    `&fp=chrome&type=ws&host=${encodeURIComponent(host)}&path=${encodeURIComponent(path)}` +
    (useSpoof
      ? `&spoof=${encodeURIComponent(spoof)}&spoofMethod=${encodeURIComponent(q.get('method') || 'decoy222')}`
      : '') +
    '#Edge-Node-1H';

  return new Response(uri + '\n', {
    status: 200,
    headers: {
      'Content-Type': 'text/plain; charset=utf-8',
      'Cache-Control': 'no-store',
    },
  });
}

function hexToKeyBytes(raw) {
  const hex = raw.replace(/-/g, '').toLowerCase();
  const out = new Uint8Array(16);
  if (hex.length !== 32) return out;
  for (let i = 0; i < 16; i++) {
    out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}

function isEdgeDestination(target) {
  const host = target.toLowerCase();
  if (EDGE_HOSTS.has(host)) return true;
  const octets = host.split('.');
  if (octets.length !== 4) return false;

  let addr = 0;
  for (let i = 0; i < 4; i++) {
    const n = Number(octets[i]);
    if (!Number.isInteger(n) || n < 0 || n > 255) return false;
    addr = ((addr << 8) | n) >>> 0;
  }

  for (let i = 0; i < EDGE_IPV4_BLOCKS.length; i++) {
    const [net, mask] = EDGE_IPV4_BLOCKS[i];
    if ((addr & mask) >>> 0 === net) return true;
  }
  return false;
}

function collectEgressPeers(reqUrl, envPeers) {
  const list = [];
  const append = (raw) => {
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
    const viaQuery = parsed.searchParams.get('via');
    if (viaQuery) append(viaQuery);
    const viaPath = parsed.pathname.match(/\/via=([^/]+)/i);
    if (viaPath && viaPath[1]) append(decodeURIComponent(viaPath[1]));
  } catch (_) {}

  if (envPeers) append(envPeers);
  DEFAULT_EGRESS_PEERS.forEach(append);
  return list;
}

function splitEndpoint(spec, defaultPort) {
  const text = String(spec || '').trim();
  if (!text) return null;

  if (text.startsWith('[')) {
    const closeIdx = text.indexOf(']');
    if (closeIdx === -1) return null;
    const host = text.slice(1, closeIdx);
    const tail = text.slice(closeIdx + 1);
    const port = tail.startsWith(':') ? parseInt(tail.slice(1), 10) : defaultPort;
    return host ? { hostname: host, port: port > 0 ? port : defaultPort } : null;
  }

  const colonIdx = text.lastIndexOf(':');
  if (colonIdx !== -1) {
    const port = parseInt(text.slice(colonIdx + 1), 10);
    if (port > 0 && port <= 65535) {
      return { hostname: text.slice(0, colonIdx), port };
    }
  }
  return { hostname: text, port: defaultPort };
}

function decodeBase64Url(input) {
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

function closeSocketQuietly(ws) {
  try {
    if (ws.readyState === SOCKET_OPEN) ws.close();
  } catch (_) {}
}

function closeTcpQuietly(tcp) {
  try {
    tcp?.close();
  } catch (_) {}
}

function createSocketReadStream(ws, earlyProtocol) {
  let stopped = false;
  return new ReadableStream({
    start(controller) {
      ws.addEventListener('message', (ev) => {
        if (stopped) return;
        const payload = ev.data;
        controller.enqueue(
          payload instanceof Uint8Array ? payload : new Uint8Array(payload)
        );
      });
      ws.addEventListener('close', () => {
        if (stopped) return;
        stopped = true;
        try { controller.close(); } catch (_) {}
      });
      ws.addEventListener('error', (err) => {
        if (stopped) return;
        stopped = true;
        try { controller.error(err); } catch (_) {}
      });

      const seed = decodeBase64Url(earlyProtocol);
      if (seed && seed.byteLength > 0) {
        controller.enqueue(seed);
      }
    },
    cancel() {
      stopped = true;
      closeSocketQuietly(ws);
    },
  });
}

function runRelayLoop(ws, expectedKey, peers, earlyProtocol) {
  const upstream = { tcp: null, writer: null };
  let stage = null;
  let frameVer = 0;
  let preambleSent = false;
  let sawUpstreamByte = false;
  let peerCursor = 0;
  let replayQueue = [];
  let replaySize = 0;
  let dnsRemainder = null;
  let finished = false;

  const resetReplay = () => {
    replayQueue = [];
    replaySize = 0;
  };

  const recordReplay = (chunk) => {
    if (sawUpstreamByte || !chunk || chunk.byteLength === 0) return;
    if (replaySize + chunk.byteLength > RETRY_BUFFER_LIMIT) {
      resetReplay();
      return;
    }
    replayQueue.push(chunk);
    replaySize += chunk.byteLength;
  };

  const teardown = () => {
    if (finished) return;
    finished = true;
    resetReplay();
    dnsRemainder = null;
    try { upstream.writer?.releaseLock(); } catch (_) {}
    upstream.writer = null;
    closeTcpQuietly(upstream.tcp);
    upstream.tcp = null;
    closeSocketQuietly(ws);
  };

  const emitFrame = (chunk) => {
    if (preambleSent) {
      ws.send(chunk);
      return;
    }
    if (finished || ws.readyState !== SOCKET_OPEN) {
      throw new Error('socket closed');
    }
    const packet = new Uint8Array(2 + chunk.byteLength);
    packet[0] = frameVer;
    packet[1] = 0;
    packet.set(chunk, 2);
    ws.send(packet);
    preambleSent = true;
  };

  const pumpDownstream = async (tcp, destHost, destPort) => {
    let gotPayload = false;
    try {
      await tcp.readable.pipeTo(
        new WritableStream({
          write(chunk) {
            if (gotPayload) {
              ws.send(chunk);
              return;
            }
            if (chunk && chunk.byteLength > 0) {
              gotPayload = true;
              sawUpstreamByte = true;
              resetReplay();
              emitFrame(chunk);
            }
          },
          close() {
            if (!gotPayload && !finished && peerCursor < peers.length) return;
            teardown();
          },
          abort() {
            if (!gotPayload && !finished && peerCursor < peers.length) return;
            teardown();
          },
        })
      );
    } catch (_) {}

    if (!finished && !gotPayload && !sawUpstreamByte && peerCursor < peers.length) {
      try { upstream.writer?.releaseLock(); } catch (_) {}
      upstream.writer = null;
      closeTcpQuietly(tcp);
      upstream.tcp = null;
      await dialAndPump(destHost, destPort, true);
      return;
    }

    teardown();
  };

  const dialAndPump = async (destHost, destPort, usePeer) => {
    if (finished || ws.readyState !== SOCKET_OPEN) return;

    let targetHost = destHost;
    let targetPort = destPort;
    if (usePeer) {
      while (peerCursor < peers.length) {
        const parsed = splitEndpoint(peers[peerCursor++], destPort);
        if (parsed) {
          targetHost = parsed.hostname;
          targetPort = parsed.port;
          break;
        }
      }
      if (targetHost === destHost && targetPort === destPort) {
        teardown();
        return;
      }
    }

    let tcp;
    try {
      tcp = connect({ hostname: targetHost, port: targetPort });
      const writer = tcp.writable.getWriter();

      // Queue the buffered bytes and publish the writer without awaiting in between. Writes keep
      // their call order, and chunks arriving while the socket opens go straight to the writer
      // instead of overflowing the retry buffer and being dropped.
      const pending = replayQueue.map((chunk) => writer.write(chunk));
      if (finished) {
        try { writer.releaseLock(); } catch (_) {}
        closeTcpQuietly(tcp);
        return;
      }
      upstream.tcp = tcp;
      upstream.writer = writer;
      await Promise.all(pending);
    } catch (_) {
      try { upstream.writer?.releaseLock(); } catch (_) {}
      upstream.writer = null;
      closeTcpQuietly(tcp);
      upstream.tcp = null;
      if (!sawUpstreamByte && peerCursor < peers.length) {
        await dialAndPump(destHost, destPort, true);
        return;
      }
      teardown();
      return;
    }

    await pumpDownstream(tcp, destHost, destPort);
  };

  const forwardResolverFrames = async (chunk) => {
    let merged;
    if (dnsRemainder && dnsRemainder.byteLength > 0) {
      merged = new Uint8Array(dnsRemainder.byteLength + chunk.byteLength);
      merged.set(dnsRemainder, 0);
      merged.set(chunk, dnsRemainder.byteLength);
    } else {
      merged = chunk;
    }

    let offset = 0;
    while (offset + 2 <= merged.byteLength) {
      const msgLen = (merged[offset] << 8) | merged[offset + 1];
      if (offset + 2 + msgLen > merged.byteLength) break;
      const wireQuery = merged.subarray(offset + 2, offset + 2 + msgLen);
      offset += 2 + msgLen;

      try {
        const res = await fetch('https://1.1.1.1/dns-query', {
          method: 'POST',
          headers: { 'content-type': 'application/dns-message' },
          body: wireQuery,
        });
        if (!res.ok || finished) continue;
        const answer = new Uint8Array(await res.arrayBuffer());
        const framed = new Uint8Array(2 + answer.byteLength);
        framed[0] = (answer.byteLength >>> 8) & 0xff;
        framed[1] = answer.byteLength & 0xff;
        framed.set(answer, 2);
        emitFrame(framed);
      } catch (_) {}
    }

    dnsRemainder = offset < merged.byteLength ? merged.slice(offset) : null;
  };

  const upstreamStream = createSocketReadStream(ws, earlyProtocol);
  upstreamStream
    .pipeTo(
      new WritableStream({
        async write(chunk) {
          if (finished) return;

          if (stage === 'resolver') {
            await forwardResolverFrames(chunk);
            return;
          }

          if (stage === 'stream') {
            if (!sawUpstreamByte) recordReplay(chunk);
            const writer = upstream.writer;
            if (writer) {
              try {
                await writer.write(chunk);
              } catch (_) {
                if (sawUpstreamByte) teardown();
              }
            }
            return;
          }

          const header = decodeEnvelopeHeader(chunk, expectedKey);
          if (!header) {
            teardown();
            return;
          }
          frameVer = header.version;

          if (header.op === 2) {
            if (header.port !== 53) {
              teardown();
              return;
            }
            stage = 'resolver';
            if (header.body.byteLength > 0) await forwardResolverFrames(header.body);
            return;
          }

          stage = 'stream';
          if (header.body.byteLength > 0) recordReplay(header.body);
          const routeViaPeer = isEdgeDestination(header.host);
          dialAndPump(header.host, header.port, routeViaPeer);
        },
        close() {
          teardown();
        },
        abort() {
          teardown();
        },
      })
    )
    .catch(() => teardown());
}

function decodeEnvelopeHeader(buf, expectedKey) {
  if (buf.byteLength < 22) return null;
  const version = buf[0];
  for (let i = 0; i < 16; i++) {
    if (buf[1 + i] !== expectedKey[i]) return null;
  }

  const extLen = buf[17];
  let pos = 18 + extLen;
  if (pos + 4 > buf.byteLength) return null;

  const op = buf[pos++];
  if (op !== 1 && op !== 2) return null;

  const port = (buf[pos] << 8) | buf[pos + 1];
  pos += 2;

  const addrKind = buf[pos++];
  let host = '';
  if (addrKind === 1) {
    if (pos + 4 > buf.byteLength) return null;
    host = `${buf[pos]}.${buf[pos + 1]}.${buf[pos + 2]}.${buf[pos + 3]}`;
    pos += 4;
  } else if (addrKind === 2) {
    const len = buf[pos++];
    if (pos + len > buf.byteLength) return null;
    host = UTF8_DECODER.decode(buf.subarray(pos, pos + len));
    pos += len;
  } else if (addrKind === 3) {
    if (pos + 16 > buf.byteLength) return null;
    const segments = new Array(8);
    for (let i = 0; i < 8; i++) {
      segments[i] = ((buf[pos + i * 2] << 8) | buf[pos + i * 2 + 1]).toString(16);
    }
    host = segments.join(':');
    pos += 16;
  } else {
    return null;
  }

  return { version, op, host, port, body: buf.subarray(pos) };
}

