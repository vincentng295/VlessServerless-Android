// Interop test: official Xray client -> bundled Worker in local workerd -> local HTTP server.
// Usage: npm run build && XRAY=/path/to/xray node test.mjs
import { Miniflare } from 'miniflare';
import { execFileSync, spawn, execFile } from 'node:child_process';
import { writeFileSync, readFileSync } from 'node:fs';
import http from 'node:http';
import os from 'node:os';

const xray = process.env.XRAY || 'xray';
const uuid = '11111111-2222-4333-8444-555555555555';
// workerd refuses loopback targets, so serve on this machine's LAN address.
const ip = Object.values(os.networkInterfaces()).flat().find((i) => i.family === 'IPv4' && !i.internal).address;
const blob = Buffer.alloc(5 << 20, 7);
const web = http.createServer((q, r) => {
  if (q.method === 'POST') { let n = 0; q.on('data', (d) => (n += d.length)); q.on('end', () => r.end(String(n))); }
  else r.end(blob);
}).listen(18080, ip);
writeFileSync('/tmp/up.bin', blob);

const keys = execFileSync(xray, ['vlessenc']).toString();
const pairs = [...keys.matchAll(/"decryption": "(.+)"\n"encryption": "(.+)"/g)];
const curl = (args) => new Promise((res) => execFile('curl', ['-s', '-m', '20', '--noproxy', '', '-x', 'socks5h://127.0.0.1:10808', ...args], { maxBuffer: 1 << 25, encoding: 'buffer' }, (e, out) => res(e ? null : out)));

let failed = 0;
for (const [auth, pair] of [['x25519', pairs[0]], ['mlkem768', pairs[1]]]) {
  for (const mode of ['native', 'xorpub', 'random']) {
    for (const wrongClient of mode === 'native' && auth === 'x25519' ? [false, true] : [false]) {
      const [dec, encr] = [pair[1], pair[2]].map((s) => s.replace('native', mode));
      const mf = new Miniflare({
        modules: true, script: readFileSync('../app/src/main/assets/worker.js', 'utf8'), port: 18787,
        compatibilityDate: '2024-09-23', compatibilityFlags: ['nodejs_compat'],
        bindings: { UUID: uuid, DECRYPTION: dec },
      });
      await mf.ready;
      writeFileSync('/tmp/c.json', JSON.stringify({
        inbounds: [{ port: 10808, listen: '127.0.0.1', protocol: 'socks' }],
        outbounds: [{ protocol: 'vless', settings: { address: '127.0.0.1', port: 18787, id: uuid, encryption: wrongClient ? 'none' : encr }, streamSettings: { network: 'ws' } }],
      }));
      const c = spawn(xray, ['run', '-c', '/tmp/c.json'], { stdio: 'ignore' });
      await new Promise((r) => setTimeout(r, 700));
      let ok = true;
      for (let i = 0; i < 3 && ok; i++) {
        const down = await curl([`http://${ip}:18080/`]);
        const up = await curl(['--data-binary', '@/tmp/up.bin', `http://${ip}:18080/`]);
        ok = !!down?.equals(blob) && String(up) === String(blob.length);
        if (wrongClient) break;
      }
      const pass = wrongClient ? !ok : ok;
      failed += !pass;
      console.log(pass ? 'PASS' : 'FAIL', auth, mode, wrongClient ? '(plaintext client rejected)' : '(3x 5MB down+up)');
      c.kill();
      await mf.dispose();
    }
  }
}
web.close();
process.exit(failed ? 1 : 0);
