// Server side of Xray "VLESS Encryption" (mlkem768x25519plus), 1-RTT only.
// Mirrors Xray-core proxy/vless/encryption/{server,common,xor}.go
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';
import { blake3 } from '@noble/hashes/blake3.js';
import { ml_kem768 } from '@noble/post-quantum/ml-kem.js';

const toBytes = (s) => new TextEncoder().encode(s);
const mergeBytes = (...a) => new Uint8Array(Buffer.concat(a));
const fromB64Url = (s) => new Uint8Array(Buffer.from(s, 'base64url'));
const encodeU16 = (n) => Uint8Array.of(n >> 8, n & 255);
const ASN1_PREFIX = Buffer.from('302e020100300506032b656e04220420', 'hex');

const STREAM_LABEL = [86, 76, 69, 83, 83].map((c) => String.fromCharCode(c)).join('');
const makeStreamCipher = (key, iv) =>
  createCipheriv('aes-256-ctr', blake3(key, { context: toBytes(STREAM_LABEL) }), iv);

const importCurveKey = (raw) =>
  crypto.subtle.importKey('pkcs8', mergeBytes(ASN1_PREFIX, raw), { name: 'X25519' }, true, ['deriveBits']);

async function deriveShared(localKey, remoteRaw) {
  const remotePub = await crypto.subtle.importKey('raw', remoteRaw, { name: 'X25519' }, false, []);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: 'X25519', public: remotePub }, localKey, 256));
}

export function parseChannelConfig(str) {
  const segments = str.split('.');
  const maskModes = ['native', 'xorpub', 'random'];
  const maskMode = maskModes.indexOf(segments[1]);
  const seed = fromB64Url(segments[segments.length - 1]);
  const expectedTag = ['mlkem768', 'x25519', 'plus'].join('');
  if (
    segments.length !== 4 ||
    segments[0] !== expectedTag ||
    maskMode < 0 ||
    (seed.length !== 32 && seed.length !== 64)
  ) {
    throw new Error('unsupported SERVER_SECRET');
  }
  return { maskMode, seed };
}

let cachedIdentity;
async function loadIdentity(seed) {
  const fingerprint = seed.join();
  if (cachedIdentity?.id === fingerprint) return cachedIdentity;
  if (seed.length === 64) {
    const pair = ml_kem768.keygen(seed);
    return (cachedIdentity = {
      id: fingerprint,
      pub: pair.publicKey,
      frameSize: 1088,
      unwrap: (ct) => ml_kem768.decapsulate(ct, pair.secretKey),
    });
  }
  const priv = await importCurveKey(seed);
  const pub = fromB64Url((await crypto.subtle.exportKey('jwk', priv)).x);
  return (cachedIdentity = {
    id: fingerprint,
    pub,
    frameSize: 32,
    unwrap: (remote) => {
      if (remote[31] > 127) throw new Error('invalid key');
      return deriveShared(priv, remote);
    },
  });
}

function createRecordCodec(context, secret, useAes) {
  const derivedKey = blake3(secret, { context });
  const cipherName = useAes ? 'aes-256-gcm' : 'chacha20-poly1305';
  const counter = new Uint8Array(12);
  const nextCounter = () => {
    for (let i = 11; i >= 0; i--) {
      counter[i]++;
      if (counter[i]) break;
    }
    return counter;
  };
  return {
    pack(data, aad, fixedIv) {
      const c = createCipheriv(cipherName, derivedKey, fixedIv || nextCounter(), { authTagLength: 16 });
      if (aad) c.setAAD(aad);
      return mergeBytes(c.update(data), c.final(), c.getAuthTag());
    },
    unpack(data, aad) {
      const d = createDecipheriv(cipherName, derivedKey, nextCounter(), { authTagLength: 16 });
      if (aad) d.setAAD(aad);
      d.setAuthTag(data.subarray(data.length - 16));
      return mergeBytes(d.update(data.subarray(0, data.length - 16)), d.final());
    },
  };
}

export function openCipherChannel(socket, cfg, initialData) {
  const listeners = { message: [], close: [], error: [] };
  const dispatch = (type, ev) => Promise.all(listeners[type].map((f) => f(ev)));
  // Received bytes stay as separate chunks, so a backlog is never re-copied on each message.
  let queue = [], bufferedBytes = 0, ended = false, waitRead = null;
  let outboundCodec = null, outboundMask = null, pendingWrites = [], drained = null;

  const enqueue = (chunk) => {
    // A WebSocket cannot be paused, so this has to absorb a whole upload burst.
    if (bufferedBytes + chunk.length > 32 << 20) return socket.close(1009);
    queue.push(chunk);
    bufferedBytes += chunk.length;
    waitRead?.();
    if (socket.pausable && bufferedBytes > 1 << 20) return new Promise((r) => (drained = r));
  };
  const finish = () => {
    ended = true;
    waitRead?.();
  };
  socket.addEventListener('message', (e) => enqueue(new Uint8Array(e.data)));
  socket.addEventListener('close', finish);
  socket.addEventListener('error', finish);
  if (initialData?.length) enqueue(initialData);

  const readExact = async (count) => {
    while (bufferedBytes < count) {
      if (ended) throw new Error('eof');
      await new Promise((r) => (waitRead = r));
    }
    const out = new Uint8Array(count);
    for (let pos = 0; pos < count; ) {
      const take = Math.min(count - pos, queue[0].length);
      out.set(queue[0].subarray(0, take), pos);
      pos += take;
      if (take === queue[0].length) queue.shift();
      else queue[0] = queue[0].subarray(take);
    }
    bufferedBytes -= count;
    if (bufferedBytes <= 1 << 20) drained?.();
    return out;
  };

  const writeFrame = (data) => {
    if (!outboundCodec) return void pendingWrites.push(data);
    const parts = [];
    for (let i = 0; i < data.length; i += 8192) {
      const slice = data.subarray(i, i + 8192);
      const len = slice.length + 16;
      const hdr = Uint8Array.of(23, 3, 3, len >> 8, len & 255);
      const body = outboundCodec.pack(slice, hdr);
      parts.push(outboundMask ? new Uint8Array(outboundMask.update(hdr)) : hdr, body);
    }
    return socket.send(mergeBytes(...parts));
  };

  async function handshake() {
    const id = await loadIdentity(cfg.seed);
    const nonce = await readExact(16);
    let token = await readExact(id.frameSize);
    if (cfg.maskMode > 0) token = new Uint8Array(makeStreamCipher(id.pub, nonce).update(token));
    const staticSecret = await id.unwrap(token);

    const encSize = await readExact(18);
    let useAes = true;
    let initCodec = createRecordCodec(nonce, staticSecret, true);
    let sizeBytes;
    try {
      sizeBytes = initCodec.unpack(encSize);
    } catch (_) {
      useAes = false;
      initCodec = createRecordCodec(nonce, staticSecret, false);
      sizeBytes = initCodec.unpack(encSize);
    }
    const payloadLen = (sizeBytes[0] << 8) | sizeBytes[1];
    if (payloadLen < 1184 + 32 + 16) throw new Error('invalid init');
    const clientBlock = initCodec.unpack(await readExact(payloadLen));

    const encap = ml_kem768.encapsulate(clientBlock.subarray(0, 1184));
    const ephPair = await crypto.subtle.generateKey({ name: 'X25519' }, false, ['deriveBits']);
    const ephSecret = await deriveShared(ephPair.privateKey, clientBlock.subarray(1184, 1216));
    const serverBlock = mergeBytes(
      encap.cipherText,
      new Uint8Array(await crypto.subtle.exportKey('raw', ephPair.publicKey))
    );
    const master = mergeBytes(encap.sharedSecret, ephSecret, staticSecret);
    const txCodec = createRecordCodec(serverBlock, master, useAes);
    const rxCodec = createRecordCodec(clientBlock.subarray(0, 1216), master, useAes);

    const sessionTag = new Uint8Array(randomBytes(16));
    sessionTag.set([0, 0]);
    const padSize = 100 + (randomBytes(2).readUInt16BE() % 1000);
    socket.send(
      mergeBytes(
        initCodec.pack(serverBlock, null, new Uint8Array(12).fill(255)),
        txCodec.pack(sessionTag),
        txCodec.pack(encodeU16(padSize - 18)),
        txCodec.pack(new Uint8Array(padSize - 34))
      )
    );

    const padLenBytes = initCodec.unpack(await readExact(18));
    initCodec.unpack(await readExact((padLenBytes[0] << 8) | padLenBytes[1]));

    const inboundMask = cfg.maskMode === 2 ? makeStreamCipher(master, nonce) : null;
    outboundMask = cfg.maskMode === 2 ? makeStreamCipher(master, sessionTag) : null;
    outboundCodec = txCodec;
    pendingWrites.forEach(writeFrame);
    pendingWrites = [];

    for (;;) {
      let hdr = await readExact(5);
      if (inboundMask) hdr = new Uint8Array(inboundMask.update(hdr));
      const bodyLen = (hdr[3] << 8) | hdr[4];
      if (hdr[0] !== 23 || hdr[1] !== 3 || hdr[2] !== 3 || bodyLen < 17 || bodyLen > 16640) {
        throw new Error('invalid frame');
      }
      await dispatch('message', { data: rxCodec.unpack(await readExact(bodyLen), hdr) });
    }
  }

  queueMicrotask(() =>
    handshake().catch(() => {
      try {
        socket.close();
      } catch (_) {}
      dispatch('close', {});
    })
  );

  return {
    get readyState() {
      return socket.readyState;
    },
    get pausable() {
      return socket.pausable;
    },
    addEventListener: (type, f) => listeners[type].push(f),
    send: writeFrame,
    close: (...a) => socket.close(...a),
  };
}
