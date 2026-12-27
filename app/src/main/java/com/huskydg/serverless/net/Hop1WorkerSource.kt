package com.huskydg.serverless.net

/**
 * Source of the Hop-1 Cloudflare Worker relay, deployed verbatim into the user's own account
 * by [CloudflareClient.deployHop1]. Based on `cloudflare-worker-hop1.js`, plus warm-up test routes
 * (/test/<UUID>/...) and a READY_AT lock on VLESS and /sub
 * (VLESS-over-WebSocket relay, Cloudflare/DoH pre-detection, GET /sub/<UUID> subscription link).
 * The UUID is bound at deploy time as a Worker plain_text variable (`env.UUID`), never hard-coded
 * here.
 */
object Hop1WorkerSource {
    const val JS: String = """
/**
 * Optimized VLESS-over-WebSocket relay for Cloudflare Workers (1-Hop or Hop 1).
 *
 * Optimizations:
 *   - Native Web Streams (`ReadableStream` + `pipeTo`) for strict upload ordering
 *     and C++ backpressure between TCP socket and WebSocket sink (eliminates
 *     unbounded concurrent write promises, `exceededMemory`, and CPU spikes).
 *   - Zero-copy 16-byte UUID comparison (no per-connection hex string allocation).
 *   - Zero-copy initial payload reference for CF-to-CF fallback (capped at 16 KB
 *     only while waiting for the first remote byte, immediately cleared).
 *   - Instant Cloudflare/DoH target pre-detection (routes 1.1.1.1, one.one.one.one,
 *     and Cloudflare IPv4 CIDRs directly via PROXYIP on attempt #1).
 *   - Short subscription endpoint: GET /sub/<UUID> returns the exact 1-hop VLESS URI
 *     with `?ed=2560` early data enabled.
 *   - UDP port 53 (DNS) relayed via Cloudflare DoH (https://1.1.1.1/dns-query).
 */
import { connect } from 'cloudflare:sockets';

const DEFAULT_UUID = '00000000-0000-4000-8000-000000000000';
const DEFAULT_PROXY_IPS = [
  'ProxyIP.SG.CMLiussss.net:443',
  'ProxyIP.HK.CMLiussss.net:443',
];
const MAX_RETRY_BYTES = 16 * 1024;
const WS_OPEN = 1;
const TEXT_DECODER = new TextDecoder();
let cachedUuidStr = '';
let cachedUuidBytes = null;

// Pre-computed Cloudflare IPv4 CIDR ranges (network uint32, mask uint32)
const CF_IPV4_CIDRS = [
  [0x01010101, 0xffffffff], // 1.1.1.1/32
  [0x01000001, 0xffffffff], // 1.0.0.1/32
  [0x6715f400, 0xfffffc00], // 103.21.244.0/22
  [0x6716c800, 0xfffffc00], // 103.22.200.0/22
  [0x671f0400, 0xfffffc00], // 103.31.4.0/22
  [0x68100000, 0xfff00000], // 104.16.0.0/12
  [0x6ca2c000, 0xffffc000], // 108.162.192.0/18
  [0x83004800, 0xfffffc00], // 131.0.72.0/22
  [0x8d654000, 0xffffc000], // 141.101.64.0/18
  [0xa29e0000, 0xfffe0000], // 162.158.0.0/15
  [0xac400000, 0xfff80000], // 172.64.0.0/13
  [0xbc726000, 0xfffff000], // 188.114.96.0/20
  [0xbe5df000, 0xfffff000], // 190.93.240.0/20
  [0xc5eaf000, 0xfffffc00], // 197.234.240.0/22
  [0xc6298000, 0xffff8000], // 198.41.128.0/17
];

const CF_HOSTNAMES = new Set([
  'one.one.one.one',
  'cloudflare-dns.com',
  '1dot1dot1dot1.cloudflare-dns.com',
  'dns.cloudflare.com',
]);

export default {
  async fetch(request, env) {
    const rawUuid = String((env && env.UUID) || DEFAULT_UUID).trim();
    if (rawUuid !== cachedUuidStr || !cachedUuidBytes) {
      cachedUuidStr = rawUuid;
      cachedUuidBytes = uuidToBytes(rawUuid);
    }
    const expectedUuidBytes = cachedUuidBytes;

    const upgradeHeader = request.headers.get('Upgrade');
    const isWebSocket = !!upgradeHeader && upgradeHeader.toLowerCase() === 'websocket';
    const url = new URL(request.url);

    // Warm-up tests are served even while VLESS is still locked.
    const testPrefix = '/test/' + rawUuid + '/';
    if (url.pathname.startsWith(testPrefix)) {
      return handleTest(url.pathname.slice(testPrefix.length), request, isWebSocket);
    }

    // VLESS and the subscription stay locked until READY_AT (epoch ms, bound at deploy).
    const waitMs = Number((env && env.READY_AT) || 0) - Date.now();
    if (waitMs > 0 && (isWebSocket || url.pathname.startsWith('/sub/'))) {
      return new Response('Warming up', {
        status: 503,
        headers: { 'Retry-After': String(Math.ceil(waitMs / 1000)) },
      });
    }

    if (!isWebSocket) {
      if (url.pathname === `/sub/${'$'}{rawUuid}`) {
        const host = url.hostname;
        const q = url.searchParams;
        const clean = (v) => String(v || '').replace(/[^A-Za-z0-9.:\-\[\]]/g, '');
        const address = clean(q.get('address')) || host;
        const spoof = clean(q.get('spoof'));
        const isIp = address.includes(':') || /^\d{1,3}(\.\d{1,3}){3}$/.test(address);
        const useSpoof = spoof !== '' && spoof.toLowerCase() !== host.toLowerCase();
        const vless =
          `vless://${'$'}{rawUuid}@${'$'}{useSpoof && !isIp ? spoof : address}:443` +
          `?encryption=none&security=tls&sni=${'$'}{encodeURIComponent(host)}` +
          `&fp=chrome&type=ws&host=${'$'}{encodeURIComponent(host)}&path=%2F` +
          (useSpoof
            ? `&spoof=${'$'}{encodeURIComponent(spoof)}&spoofMethod=${'$'}{encodeURIComponent(q.get('method') || 'decoy222')}`
            : '') +
          '#CF-Worker-1Hop';
        return new Response(vless + '\n', {
          status: 200,
          headers: {
            'Content-Type': 'text/plain; charset=utf-8',
            'Cache-Control': 'no-store',
          },
        });
      }
      return new Response('OK', { status: 200, headers: { 'Content-Type': 'text/plain' } });
    }

    const proxyIps = resolveProxyIpList(request.url, env && env.PROXYIP);
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    server.accept();

    const earlyDataHeader = request.headers.get('sec-websocket-protocol') || '';
    handleVlessWebSocket(server, expectedUuidBytes, proxyIps, earlyDataHeader);

    return new Response(null, { status: 101, webSocket: client });
  },
};

const MAX_TEST_BYTES = 256 * 1024;

async function handleTest(name, request, isWebSocket) {
  const noStore = { 'Cache-Control': 'no-store' };

  if (name === 'ping') {
    return Response.json({ ok: true, colo: (request.cf && request.cf.colo) || '' }, { headers: noStore });
  }

  if (name === 'echo' && request.method === 'POST') {
    const body = await request.arrayBuffer();
    if (body.byteLength > MAX_TEST_BYTES) return new Response('Too large', { status: 413 });
    return new Response(body, { headers: noStore });
  }

  if (name === 'download') {
    const asked = Number(new URL(request.url).searchParams.get('bytes')) || 0;
    const out = new Uint8Array(Math.max(0, Math.min(asked, MAX_TEST_BYTES)));
    for (let i = 0; i < out.length; i += 65536) {
      crypto.getRandomValues(out.subarray(i, i + 65536));
    }
    return new Response(out, { headers: noStore });
  }

  if (name === 'tcp') {
    // Checks that outbound TCP (the thing VLESS needs) works.
    let socket;
    try {
      socket = connect({ hostname: 'example.com', port: 80 });
      const writer = socket.writable.getWriter();
      await writer.write(new TextEncoder().encode(
        'HEAD / HTTP/1.1\r\nHost: example.com\r\nConnection: close\r\n\r\n'
      ));
      const { value } = await socket.readable.getReader().read();
      const ok = !!value && TEXT_DECODER.decode(value).startsWith('HTTP/');
      return new Response(ok ? 'OK' : 'FAIL', { status: ok ? 200 : 502, headers: noStore });
    } catch (_) {
      return new Response('FAIL', { status: 502, headers: noStore });
    } finally {
      safeCloseSocket(socket);
    }
  }

  if (name === 'ws' && isWebSocket) {
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    server.accept();
    server.addEventListener('message', (event) => server.send(event.data));
    return new Response(null, { status: 101, webSocket: client });
  }

  return new Response('Not found', { status: 404 });
}

function uuidToBytes(uuidStr) {
  const hex = uuidStr.replace(/-/g, '').toLowerCase();
  const out = new Uint8Array(16);
  if (hex.length !== 32) return out;
  for (let i = 0; i < 16; i++) {
    out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}

function isCloudflareTarget(address) {
  const host = address.toLowerCase();
  if (CF_HOSTNAMES.has(host)) return true;
  const parts = host.split('.');
  if (parts.length !== 4) return false;
  let ip = 0;
  for (let i = 0; i < 4; i++) {
    const n = Number(parts[i]);
    if (!Number.isInteger(n) || n < 0 || n > 255) return false;
    ip = ((ip << 8) | n) >>> 0;
  }
  for (let i = 0; i < CF_IPV4_CIDRS.length; i++) {
    const [net, mask] = CF_IPV4_CIDRS[i];
    if ((ip & mask) >>> 0 === net) return true;
  }
  return false;
}

function resolveProxyIpList(reqUrl, envProxyIp) {
  const out = [];
  const push = (raw) => {
    String(raw || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean)
      .forEach((item) => {
        if (!out.includes(item)) out.push(item);
      });
  };
  try {
    const u = new URL(reqUrl);
    const q = u.searchParams.get('proxyip');
    if (q) push(q);
    const m = u.pathname.match(/\/proxyip=([^/]+)/i);
    if (m && m[1]) push(decodeURIComponent(m[1]));
  } catch (_) {}
  if (envProxyIp) push(envProxyIp);
  DEFAULT_PROXY_IPS.forEach(push);
  return out;
}

function parseHostPort(spec, fallbackPort) {
  const s = String(spec || '').trim();
  if (!s) return null;
  if (s.startsWith('[')) {
    const end = s.indexOf(']');
    if (end === -1) return null;
    const host = s.slice(1, end);
    const rest = s.slice(end + 1);
    const port = rest.startsWith(':') ? parseInt(rest.slice(1), 10) : fallbackPort;
    return host ? { hostname: host, port: port > 0 ? port : fallbackPort } : null;
  }
  const idx = s.lastIndexOf(':');
  if (idx !== -1) {
    const p = parseInt(s.slice(idx + 1), 10);
    if (p > 0 && p <= 65535) return { hostname: s.slice(0, idx), port: p };
  }
  return { hostname: s, port: fallbackPort };
}

function base64ToBytes(b64Url) {
  if (!b64Url) return null;
  try {
    const b64 = b64Url.replace(/-/g, '+').replace(/_/g, '/');
    const bin = atob(b64);
    const buf = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) buf[i] = bin.charCodeAt(i);
    return buf;
  } catch (_) {
    return null;
  }
}

function safeCloseWs(ws) {
  try {
    if (ws.readyState === WS_OPEN) ws.close();
  } catch (_) {}
}

function safeCloseSocket(socket) {
  try {
    socket?.close();
  } catch (_) {}
}

function makeReadableWebSocketStream(ws, earlyDataHeader) {
  let cancelled = false;
  return new ReadableStream({
    start(controller) {
      ws.addEventListener('message', (event) => {
        if (cancelled) return;
        const data = event.data;
        controller.enqueue(data instanceof Uint8Array ? data : new Uint8Array(data));
      });
      ws.addEventListener('close', () => {
        if (cancelled) return;
        cancelled = true;
        try { controller.close(); } catch (_) {}
      });
      ws.addEventListener('error', (err) => {
        if (cancelled) return;
        cancelled = true;
        try { controller.error(err); } catch (_) {}
      });
      const early = base64ToBytes(earlyDataHeader);
      if (early && early.byteLength > 0) {
        controller.enqueue(early);
      }
    },
    cancel() {
      cancelled = true;
      safeCloseWs(ws);
    },
  });
}

function handleVlessWebSocket(ws, expectedUuidBytes, proxyIps, earlyDataHeader) {
  const remote = { socket: null, writer: null };
  let mode = null; // 'tcp' | 'dns'
  let vlessVersion = 0;
  let sentVlessHeader = false;
  let hasIncomingData = false;
  let fallbackIndex = 0;
  let retryChunks = [];
  let retryBytes = 0;
  let dnsPending = null;
  let closed = false;

  const clearRetry = () => {
    retryChunks = [];
    retryBytes = 0;
  };

  const trackRetry = (chunk) => {
    if (hasIncomingData || !chunk || chunk.byteLength === 0) return;
    if (retryBytes + chunk.byteLength > MAX_RETRY_BYTES) {
      clearRetry();
      return;
    }
    retryChunks.push(chunk);
    retryBytes += chunk.byteLength;
  };

  const shutdown = () => {
    if (closed) return;
    closed = true;
    clearRetry();
    dnsPending = null;
    try { remote.writer?.releaseLock(); } catch (_) {}
    remote.writer = null;
    safeCloseSocket(remote.socket);
    remote.socket = null;
    safeCloseWs(ws);
  };

  const sendToWs = (data) => {
    if (sentVlessHeader) {
      ws.send(data);
      return;
    }
    if (closed || ws.readyState !== WS_OPEN) throw new Error('ws closed');
    const merged = new Uint8Array(2 + data.byteLength);
    merged[0] = vlessVersion;
    merged[1] = 0;
    merged.set(data, 2);
    ws.send(merged);
    sentVlessHeader = true;
  };

  const pipeRemoteToWs = async (socket, origHost, origPort) => {
    let sawData = false;
    try {
      await socket.readable.pipeTo(
        new WritableStream({
          write(chunk) {
            if (sawData) {
              ws.send(chunk);
              return;
            }
            if (chunk && chunk.byteLength > 0) {
              sawData = true;
              hasIncomingData = true;
              clearRetry();
              sendToWs(chunk);
            }
          },
          close() {
            if (!sawData && !closed && fallbackIndex < proxyIps.length) return;
            shutdown();
          },
          abort() {
            if (!sawData && !closed && fallbackIndex < proxyIps.length) return;
            shutdown();
          },
        })
      );
    } catch (_) {
    }

    if (!closed && !sawData && !hasIncomingData && fallbackIndex < proxyIps.length) {
      try { remote.writer?.releaseLock(); } catch (_) {}
      remote.writer = null;
      safeCloseSocket(socket);
      remote.socket = null;
      await connectAndPipe(origHost, origPort, true);
      return;
    }

    shutdown();
  };

  const connectAndPipe = async (origHost, origPort, useFallback) => {
    if (closed || ws.readyState !== WS_OPEN) return;
    let host = origHost;
    let port = origPort;
    if (useFallback) {
      while (fallbackIndex < proxyIps.length) {
        const parsed = parseHostPort(proxyIps[fallbackIndex++], origPort);
        if (parsed) {
          host = parsed.hostname;
          port = parsed.port;
          break;
        }
      }
      if (host === origHost && port === origPort) {
        shutdown();
        return;
      }
    }

    let socket;
    try {
      socket = connect({ hostname: host, port });
      const writer = socket.writable.getWriter();
      if (retryChunks.length > 0) {
        const snapshotLen = retryChunks.length;
        for (let i = 0; i < snapshotLen; i++) {
          await writer.write(retryChunks[i]);
        }
        for (let i = snapshotLen; i < retryChunks.length; i++) {
          await writer.write(retryChunks[i]);
        }
      }
      if (closed) {
        try { writer.releaseLock(); } catch (_) {}
        safeCloseSocket(socket);
        return;
      }
      remote.socket = socket;
      remote.writer = writer;
    } catch (_) {
      try { remote.writer?.releaseLock(); } catch (_) {}
      remote.writer = null;
      safeCloseSocket(socket);
      remote.socket = null;
      if (!hasIncomingData && fallbackIndex < proxyIps.length) {
        await connectAndPipe(origHost, origPort, true);
        return;
      }
      shutdown();
      return;
    }

    await pipeRemoteToWs(socket, origHost, origPort);
  };

  const handleDnsChunk = async (chunk) => {
    let combined;
    if (dnsPending && dnsPending.byteLength > 0) {
      combined = new Uint8Array(dnsPending.byteLength + chunk.byteLength);
      combined.set(dnsPending, 0);
      combined.set(chunk, dnsPending.byteLength);
    } else {
      combined = chunk;
    }
    let off = 0;
    while (off + 2 <= combined.byteLength) {
      const qLen = (combined[off] << 8) | combined[off + 1];
      if (off + 2 + qLen > combined.byteLength) break;
      const query = combined.subarray(off + 2, off + 2 + qLen);
      off += 2 + qLen;
      try {
        const resp = await fetch('https://1.1.1.1/dns-query', {
          method: 'POST',
          headers: { 'content-type': 'application/dns-message' },
          body: query,
        });
        if (!resp.ok || closed) continue;
        const ans = new Uint8Array(await resp.arrayBuffer());
        const out = new Uint8Array(2 + ans.byteLength);
        out[0] = (ans.byteLength >>> 8) & 0xff;
        out[1] = ans.byteLength & 0xff;
        out.set(ans, 2);
        sendToWs(out);
      } catch (_) {}
    }
    dnsPending = off < combined.byteLength ? combined.slice(off) : null;
  };

  const readableWs = makeReadableWebSocketStream(ws, earlyDataHeader);
  readableWs
    .pipeTo(
      new WritableStream({
        async write(chunk) {
          if (closed) return;

          if (mode === 'dns') {
            await handleDnsChunk(chunk);
            return;
          }

          if (mode === 'tcp') {
            if (!hasIncomingData) trackRetry(chunk);
            const writer = remote.writer;
            if (writer) {
              try {
                await writer.write(chunk);
              } catch (_) {
                if (hasIncomingData) shutdown();
              }
            }
            return;
          }

          const parsed = parseVlessHeader(chunk, expectedUuidBytes);
          if (!parsed) {
            shutdown();
            return;
          }
          vlessVersion = parsed.version;

          if (parsed.cmd === 2) {
            if (parsed.port !== 53) {
              shutdown();
              return;
            }
            mode = 'dns';
            if (parsed.payload.byteLength > 0) await handleDnsChunk(parsed.payload);
            return;
          }

          mode = 'tcp';
          if (parsed.payload.byteLength > 0) trackRetry(parsed.payload);
          const startWithProxy = isCloudflareTarget(parsed.address);
          connectAndPipe(parsed.address, parsed.port, startWithProxy);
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

function parseVlessHeader(buf, expectedUuidBytes) {
  if (buf.byteLength < 22) return null;
  const version = buf[0];
  for (let i = 0; i < 16; i++) {
    if (buf[1 + i] !== expectedUuidBytes[i]) return null;
  }

  const addonsLen = buf[17];
  let off = 18 + addonsLen;
  if (off + 4 > buf.byteLength) return null;

  const cmd = buf[off++];
  if (cmd !== 1 && cmd !== 2) return null;

  const port = (buf[off] << 8) | buf[off + 1];
  off += 2;

  const addrType = buf[off++];
  let address = '';
  if (addrType === 1) {
    if (off + 4 > buf.byteLength) return null;
    address = `${'$'}{buf[off]}.${'$'}{buf[off + 1]}.${'$'}{buf[off + 2]}.${'$'}{buf[off + 3]}`;
    off += 4;
  } else if (addrType === 2) {
    const len = buf[off++];
    if (off + len > buf.byteLength) return null;
    address = TEXT_DECODER.decode(buf.subarray(off, off + len));
    off += len;
  } else if (addrType === 3) {
    if (off + 16 > buf.byteLength) return null;
    const parts = new Array(8);
    for (let i = 0; i < 8; i++) {
      parts[i] = ((buf[off + i * 2] << 8) | buf[off + i * 2 + 1]).toString(16);
    }
    address = parts.join(':');
    off += 16;
  } else {
    return null;
  }

  return { version, cmd, address, port, payload: buf.subarray(off) };
}

"""
}
