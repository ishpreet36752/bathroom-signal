const {start} = require('../receiver/receiver.cjs');
const {spawn} = require('node:child_process');
const {once} = require('node:events');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const https = require('node:https');

async function run() {
  const folder = fs.mkdtempSync(path.join(process.cwd(), 'feed-test-'));
  const address = process.argv[2];
  const {phone, desktop, certificate} = start(address, folder);
  try {
    await once(desktop, 'listening');
    const status = async () => (await fetch('http://127.0.0.1:47880/status')).json();
    const initial = await status();
    assert.ok(initial.qr.startsWith('data:image/gif'));
    const response = await new Promise((resolve, reject) => {
      const request = https.request({
        hostname: address, port: 47881, path: '/readings', method: 'POST',
        ca: certificate
      }, response => { response.resume(); resolve(response.statusCode); });
      request.on('error', reject);
      request.end('[]');
    });
    assert.equal(response, 401);
    const java = spawn(process.argv[3], ['-cp', process.argv[4], 'app.bathroomsignal.FeedTrial'],
      {stdio:['pipe', 'inherit', 'inherit']});
    java.stdin.end(initial.pairing + '\n');
    assert.equal((await once(java, 'exit'))[0], 0);
    const data = await status();
    assert.equal(data.count, 1);
    assert.equal(data.labels.Bathroom, 1);
    const rows = fs.readFileSync(path.join(folder, data.file), 'utf8').trim().split('\r\n');
    assert.equal(rows.length, 2);
    assert.ok(rows[1].includes('Bathroom,outside'));
    assert.ok(rows[1].includes('12.3456'));
    console.log('Authentication, TLS, labeling, CSV persistence and duplicate checks passed.');
  } finally {
    phone.close();
    desktop.close();
  }
}
run().catch(error => {console.error(error); process.exitCode = 1;});
