const c = require('crypto'), z = require('zlib'), fs = require('fs'), path = require('path');
const secret = Buffer.from('000102030405060708090a0b0c0d0e0f10111213', 'hex');
const mac = s => c.createHmac('sha256', secret).update(s).digest();
const A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
const bits = [...secret].map(b => b.toString(2).padStart(8, '0')).join('');
const code = bits.match(/.{5}/g).map(b => A[parseInt(b, 2)]).join('').match(/.{4}/g).join('-');
const firstNonce = Buffer.from('a0a1a2a3a4a5a6a7a8a9aaab', 'hex'), nonce = Buffer.from('b0b1b2b3b4b5b6b7b8b9babb', 'hex');
const msg = { v: 1, from: 'aabb', have: { aabb: 7 }, devices: [{ id: 'aabb', name: 'موبايل', kind: 'android', at: 5, hidden: false }],
  networks: [{ key: 'wifi:البيت', kind: 'wifi', name: 'البيت', at: 5 }], prefs: [{ key: 'wifi:البيت', at: 6, hotspot: 'aabb' }],
  usage: { aabb: { 'wifi:البيت': [[495000, 123456789012, 42, 7]] } } };
const g = c.createCipheriv('aes-256-gcm', mac('homenet1 enc'), nonce);
g.setAAD(Buffer.from(`homenet1|3|${firstNonce.toString('hex')}`));
const ct = Buffer.concat([g.update(z.gzipSync(JSON.stringify(msg))), g.final()]);
fs.writeFileSync(path.join(__dirname, 'crypto.json'), JSON.stringify({ secret: secret.toString('hex'), code,
  tag: mac('homenet1 tag').subarray(0, 8).toString('hex'), encKey: mac('homenet1 enc').toString('hex'),
  firstNonce: firstNonce.toString('hex'), frame3: Buffer.concat([nonce, ct, g.getAuthTag()]).toString('hex') }, null, 2) + '\n');
