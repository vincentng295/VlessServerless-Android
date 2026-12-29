// Server side of Xray "VLESS Encryption" (mlkem768x25519plus), 1-RTT only.
// Mirrors Xray-core proxy/vless/encryption/{server,common,xor}.go
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';
import { blake3 } from '@noble/hashes/blake3.js';
import { ml_kem768 } from '@noble/post-quantum/ml-kem.js';

const enc = (s) => new TextEncoder().encode(s);
const cat = (...a) => new Uint8Array(Buffer.concat(a));
const b64 = (s) => new Uint8Array(Buffer.from(s, 'base64url'));
const u16 = (n) => Uint8Array.of(n >> 8, n & 255);
const PKCS8 = Buffer.from('302e020100300506032b656e04220420', 'hex');

const ctr = (key, iv) => createCipheriv('aes-256-ctr', blake3(key, { context: enc('VLESS') }), iv);

const importX = (raw) => crypto.subtle.importKey('pkcs8', cat(PKCS8, raw), { name: 'X25519' }, true, ['deriveBits']);
async function ecdh(privateKey, peer) {
  const pub = await crypto.subtle.importKey('raw', peer, { name: 'X25519' }, false, []);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: 'X25519', public: pub }, privateKey, 256));
}

export function parseDecryption(str) {
  const p = str.split('.');
  const xorMode = ['native', 'xorpub', 'random'].indexOf(p[1]);
  const key = b64(p[p.length - 1]);
  // One key only: relay chains and custom padding are not implemented.
  if (p.length !== 4 || p[0] !== 'mlkem768x25519plus' || xorMode < 0 || (key.length !== 32 && key.length !== 64)) {
    throw new Error('unsupported SERVER_SECRET');
  }
  return { xorMode, key };
}

let cached; // static key material, reused for the lifetime of the isolate
async function staticKey(key) {
  if (cached?.id === key.join()) return cached;
  if (key.length === 64) {
    const k = ml_kem768.keygen(key);
    return (cached = { id: key.join(), pk: k.publicKey, size: 1088, open: (ct) => ml_kem768.decapsulate(ct, k.secretKey) });
  }
  const sk = await importX(key);
  const pk = b64((await crypto.subtle.exportKey('jwk', sk)).x);
  return (cached = {
    id: key.join(), pk, size: 32,
    open: (peer) => {
      if (peer[31] > 127) throw new Error('bad public key');
      return ecdh(sk, peer);
    },
  });
}

function aead(context, key, aes) {
  const k = blake3(key, { context });
  const alg = aes ? 'aes-256-gcm' : 'chacha20-poly1305';
  const nonce = new Uint8Array(12);
  const next = () => {
    for (let i = 11; i >= 0; i--) {
      nonce[i]++;
      if (nonce[i]) break; // `++nonce[i]` would evaluate to 256, not 0, on wrap
    }
    return nonce;
  };
  return {
    seal(data, ad, fixed) {
      const c = createCipheriv(alg, k, fixed || next(), { authTagLength: 16 });
      if (ad) c.setAAD(ad);
      return cat(c.update(data), c.final(), c.getAuthTag());
    },
    open(data, ad) {
      const d = createDecipheriv(alg, k, next(), { authTagLength: 16 });
      if (ad) d.setAAD(ad);
      d.setAuthTag(data.subarray(data.length - 16));
      return cat(d.update(data.subarray(0, data.length - 16)), d.final());
    },
  };
}

/** Wraps a server WebSocket: 'message' events carry plaintext, send() encrypts. */
export function secureWebSocket(ws, cfg, early) {
  const on = { message: [], close: [], error: [] };
  const emit = (type, ev) => on[type].forEach((f) => f(ev));
  let buf = new Uint8Array(0), eof = false, wake = null;
  let out = null, outMask = null, queued = [];

  const push = (d) => {
    if (buf.length + d.length > 4 << 20) return ws.close(1009);
    buf = buf.length ? cat(buf, d) : d;
    wake?.();
  };
  const end = () => { eof = true; wake?.(); };
  ws.addEventListener('message', (e) => push(new Uint8Array(e.data)));
  ws.addEventListener('close', end);
  ws.addEventListener('error', end);
  if (early?.length) push(early);

  const read = async (n) => {
    while (buf.length < n) {
      if (eof) throw new Error('eof');
      await new Promise((r) => (wake = r));
    }
    const head = buf.slice(0, n);
    buf = buf.subarray(n);
    return head;
  };

  const send = (data) => {
    if (!out) return void queued.push(data);
    const records = [];
    for (let i = 0; i < data.length; i += 8192) {
      const part = data.subarray(i, i + 8192);
      const n = part.length + 16;
      const header = Uint8Array.of(23, 3, 3, n >> 8, n & 255);
      const body = out.seal(part, header);
      records.push(outMask ? new Uint8Array(outMask.update(header)) : header, body);
    }
    ws.send(cat(...records));
  };

  async function run() {
    const nfs = await staticKey(cfg.key);
    const iv = await read(16);
    let relay = await read(nfs.size);
    if (cfg.xorMode > 0) relay = new Uint8Array(ctr(nfs.pk, iv).update(relay));
    const nfsKey = await nfs.open(relay);

    const encLen = await read(18);
    let aes = true, hs = aead(iv, nfsKey, true), lenBytes;
    try { lenBytes = hs.open(encLen); } catch (_) {
      aes = false;
      hs = aead(iv, nfsKey, false);
      lenBytes = hs.open(encLen);
    }
    const length = (lenBytes[0] << 8) | lenBytes[1];
    // length 32 would be 0-RTT. We issue 0-second tickets, so clients never send it.
    if (length < 1184 + 32 + 16) throw new Error('bad client hello');
    const peer = hs.open(await read(length));

    const kem = ml_kem768.encapsulate(peer.subarray(0, 1184));
    const eph = await crypto.subtle.generateKey({ name: 'X25519' }, false, ['deriveBits']);
    const x = await ecdh(eph.privateKey, peer.subarray(1184, 1216));
    const serverPub = cat(kem.cipherText, new Uint8Array(await crypto.subtle.exportKey('raw', eph.publicKey)));
    const united = cat(kem.sharedSecret, x, nfsKey);
    const tx = aead(serverPub, united, aes);
    const rx = aead(peer.subarray(0, 1216), united, aes);

    const ticket = new Uint8Array(randomBytes(16));
    ticket.set([0, 0]); // lifetime 0: a Worker isolate cannot keep sessions reliably
    const pad = 100 + (randomBytes(2).readUInt16BE() % 1000);
    ws.send(cat(
      hs.seal(serverPub, null, new Uint8Array(12).fill(255)),
      tx.seal(ticket),
      tx.seal(u16(pad - 18)),
      tx.seal(new Uint8Array(pad - 34)),
    ));

    const padLen = hs.open(await read(18));
    hs.open(await read((padLen[0] << 8) | padLen[1]));

    const inMask = cfg.xorMode === 2 ? ctr(united, iv) : null;
    outMask = cfg.xorMode === 2 ? ctr(united, ticket) : null;
    out = tx;
    queued.forEach(send);
    queued = [];

    for (;;) {
      let header = await read(5);
      if (inMask) header = new Uint8Array(inMask.update(header));
      const n = (header[3] << 8) | header[4];
      if (header[0] !== 23 || header[1] !== 3 || header[2] !== 3 || n < 17 || n > 16640) throw new Error('bad record');
      emit('message', { data: rx.open(await read(n), header) });
    }
  }

  // Deferred so that the caller can attach its listeners first.
  queueMicrotask(() => run().catch(() => {
    try { ws.close(); } catch (_) {}
    emit('close', {});
  }));

  return {
    get readyState() { return ws.readyState; },
    addEventListener: (type, f) => on[type].push(f),
    send,
    close: (...a) => ws.close(...a),
  };
}
