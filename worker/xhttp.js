// Server side of XHTTP "packet-up": one long GET carries the downlink and the uplink arrives as
// numbered POSTs. All requests of a session meet in one Durable Object. The session is exposed with
// the small part of the WebSocket interface the relay already uses.
const STATE_OPEN = 1;
const STATE_CLOSED = 3;
// Out-of-order uploads held while an earlier one is missing (Xray's scMaxBufferedPosts).
const MAX_PENDING = 30;
// How long a session may wait for its download request.
const ATTACH_TIMEOUT_MS = 30_000;

// Sent to clients as the link's "extra"; keep in step with XHTTP_EXTRA in HopUriBuilder.kt.
export const XHTTP_EXTRA = {
  xPaddingObfsMode: true,
  xPaddingMethod: 'tokenish',
  xPaddingPlacement: 'cookie',
  xPaddingKey: '_cid',
  xPaddingBytes: '100-600',
};

const BASE62 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';

// The response side of the padding, as an Xray server sends it. "tokenish" sizes are counted after
// HPACK Huffman coding, which shrinks base62 text to about 0.8 bytes per character.
export function withPadding(response) {
  const [min, max] = XHTTP_EXTRA.xPaddingBytes.split('-').map(Number);
  const length = Math.round((min + Math.random() * (max - min)) / 0.8);
  const random = crypto.getRandomValues(new Uint8Array(length));
  const value = Array.from(random, (b) => BASE62[b % 62]).join('');
  const out = new Response(response.body, response);
  out.headers.append('Set-Cookie', `${XHTTP_EXTRA.xPaddingKey}=${value}; Path=/`);
  return out;
}

export function openPacketChannel() {
  const pipe =
    typeof IdentityTransformStream === 'function' ? new IdentityTransformStream() : new TransformStream();
  const writer = pipe.writable.getWriter();
  const listeners = { message: [], close: [], error: [] };
  const pending = new Map();
  let nextSeq = 0;
  let chain = Promise.resolve();
  let attached = false;
  let state = STATE_OPEN;

  const close = () => {
    if (state !== STATE_OPEN) return;
    state = STATE_CLOSED;
    clearTimeout(attachTimer);
    pending.clear();
    writer.close().catch(() => {});
    listeners.close.forEach((f) => f({}));
  };

  const attachTimer = setTimeout(close, ATTACH_TIMEOUT_MS);

  // The response was cancelled, i.e. the client went away.
  writer.closed.catch(close);

  // Delivers every upload that is now in order. A listener may return a promise to slow it down.
  const drain = async () => {
    while (state === STATE_OPEN && pending.has(nextSeq)) {
      const data = pending.get(nextSeq);
      pending.delete(nextSeq++);
      if (data.byteLength === 0) continue;
      for (const f of listeners.message) await f({ data });
    }
  };

  return {
    pausable: true,
    get readyState() {
      return state;
    },
    addEventListener: (type, f) => listeners[type].push(f),
    send(chunk) {
      if (state !== STATE_OPEN) return Promise.resolve();
      return writer.write(chunk).catch(close);
    },
    close,
    async push(seq, data) {
      if (state !== STATE_OPEN) return false;
      if (seq < nextSeq) return true;
      pending.set(seq, data);
      if (pending.size > MAX_PENDING) {
        close();
        return false;
      }
      chain = chain.then(drain).catch(close);
      await chain;
      return true;
    },
    // The download request; a session has exactly one.
    attach() {
      if (attached || state !== STATE_OPEN) return new Response(null, { status: 409 });
      attached = true;
      clearTimeout(attachTimer);
      return new Response(pipe.readable, {
        status: 200,
        headers: {
          'Content-Type': 'text/event-stream',
          'Cache-Control': 'no-store',
          'X-Accel-Buffering': 'no',
        },
      });
    },
  };
}
