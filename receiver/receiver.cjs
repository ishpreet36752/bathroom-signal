const http = require('node:http');
const https = require('node:https');
const os = require('node:os');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync, spawn } = require('node:child_process');
const qrCode = require('qrcode-generator');

const PORT = 47881;
const DESKTOP = '127.0.0.1:47880';
const columns = [
  'row_id', 'timestamp_utc', 'session_id', 'calibration_id', 'event', 'user_label', 'zone',
  'observation', 'source', 'wifi_dbm', 'wifi_low_dbm', 'wifi_high_dbm', 'wifi_frequency_mhz',
  'wifi_radio_id', 'location_latitude', 'location_longitude', 'location_accuracy_m',
  'location_provider', 'location_age_ms', 'gps_latitude', 'gps_longitude', 'gps_accuracy_m', 'gps_age_ms'
];

function address() {
  const networks = Object.entries(os.networkInterfaces()).filter(([name]) => !/virtual|vethernet|loopback|wsl/i.test(name));
  const ips = networks.flatMap(([, entries]) => entries).filter(entry =>
    entry.family === 'IPv4' && !entry.internal && /^(192\.168\.|10\.|172\.(1[6-9]|2\d|3[01])\.)/.test(entry.address));
  if (!ips.length) throw new Error('Connect this PC to your home network and restart the receiver.');
  return ips[0].address;
}

function certificate(ip) {
  const tool = process.platform === 'win32' ? 'C:\\Program Files\\Git\\mingw64\\bin\\openssl.exe' : 'openssl';
  const folder = fs.mkdtempSync(path.join(os.tmpdir(), 'bathroom-signal-'));
  const key = path.join(folder, 'key.pem');
  const cert = path.join(folder, 'cert.pem');
  try {
    execFileSync(tool, ['req', '-new', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1',
      '-days', '7', '-nodes', '-subj', '/CN=Bathroom Signal', '-addext', 'subjectAltName=IP:' + ip,
      '-keyout', key, '-out', cert], { windowsHide: true, stdio: 'pipe' });
    return { key: fs.readFileSync(key), cert: fs.readFileSync(cert), minVersion: 'TLSv1.2' };
  } finally {
    for (const file of [key, cert]) if (fs.existsSync(file)) fs.unlinkSync(file);
    fs.rmdirSync(folder);
  }
}

function csvCell(value) {
  if (value == null) return '';
  const text = String(value);
  return /[,"\n\r]/.test(text) ? '"' + text.replaceAll('"', '""') + '"' : text;
}

function start(ip, folder) {
  const tls = certificate(ip);
  const fingerprint = crypto.createHash('sha256').update(new crypto.X509Certificate(tls.cert).raw).digest('base64url');
  const secret = crypto.randomBytes(16).toString('base64url');
  const pairing = 'bathroomsignal://pair/' + ip + '/' + fingerprint + '/' + secret;
  const qr = qrCode(0, 'M');
  qr.addData(pairing);
  qr.make();
  let lastContact = 0;
  const data = { pairing, qr: qr.createDataURL(5, 20), file: '', rows: [], count: 0, labels: {} };
  const seen = new Set();
  const file = 'trial-' + new Date().toISOString().replace(/[:.]/g, '-') + '.csv';
  const output = path.join(folder, file);
  const page = fs.readFileSync(path.join(__dirname, 'dashboard.html'));
  const desktop = http.createServer((req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Frame-Options', 'DENY');
    res.setHeader('Cross-Origin-Resource-Policy', 'same-origin');
    if (req.headers.host !== DESKTOP || req.headers['sec-fetch-site'] === 'cross-site') {
      return res.writeHead(403).end();
    }
    if (req.method === 'POST' && req.url === '/stop' && req.headers.origin === 'http://' + DESKTOP
        && req.headers['x-receiver-action'] === 'stop') {
      res.writeHead(204).end();
      phone.close();
      desktop.close();
      return;
    }
    if (req.method !== 'GET') return res.writeHead(405).end();
    if (req.url === '/') return res.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'}).end(page);
    if (req.url === '/status') {
      return res.writeHead(200, {'Content-Type': 'application/json'}).end(JSON.stringify({
        ...data, connected: Date.now() - lastContact < 15000
      }));
    }
    res.writeHead(404).end();
  });
  const phone = https.createServer(tls, (req, res) => {
    if (req.method !== 'POST' || req.url !== '/readings') return res.writeHead(404).end();
    const auth = Buffer.from(req.headers.authorization || '');
    const expected = Buffer.from('Bearer ' + secret);
    if (auth.length !== expected.length || !crypto.timingSafeEqual(auth, expected)) {
      return res.writeHead(401).end();
    }
    let bytes = 0;
    const chunks = [];
    req.on('data', chunk => {
      bytes += chunk.length;
      if (bytes > 256 * 1024) req.destroy();
      else chunks.push(chunk);
    });
    req.on('end', () => {
      let batch;
      try { batch = JSON.parse(Buffer.concat(chunks).toString('utf8')); }
      catch { return res.writeHead(400).end(); }
      if (!Array.isArray(batch) || batch.length > 64 || batch.some(row =>
          !row || typeof row !== 'object' || !/^[a-f0-9-]{36}$/.test(row.row_id)
          || typeof row.event !== 'string' || typeof row.timestamp_utc !== 'string'
          || !['', 'Bathroom', 'Hallway', 'Other room', 'Moving'].includes(row.user_label || '')
          || columns.some(key => row[key] != null && !['string', 'number'].includes(typeof row[key])))) {
        return res.writeHead(400).end();
      }
      const pending = new Map(batch.filter(row => !seen.has(row.row_id)).map(row => [row.row_id, row]));
      if (pending.size) {
        const lines = Array.from(pending.values(), row => columns.map(key => csvCell(row[key])).join(','));
        try {
          fs.mkdirSync(folder, {recursive: true});
          const header = data.file ? '' : columns.join(',') + '\r\n';
          fs.appendFileSync(output, header + lines.join('\r\n') + '\r\n', {encoding: 'utf8', flush: true});
        } catch (error) {
          console.error('Failed to write trial data:', error.message);
          return res.writeHead(503).end();
        }
        data.file = file;
        for (const [id, row] of pending) {
          seen.add(id);
          data.count++;
          if (row.user_label && ['monitor_sample', 'detection'].includes(row.event)) {
            data.labels[row.user_label] = (data.labels[row.user_label] || 0) + 1;
          }
          data.rows.unshift(row);
        }
        data.rows.length = Math.min(data.rows.length, 18);
      }
      lastContact = Date.now();
      res.writeHead(204).end();
    });
  });
  const failed = error => {
    console.error(error.message);
    desktop.close();
    phone.close();
    process.exitCode = 1;
  };
  phone.on('error', failed);
  desktop.on('error', failed);
  phone.listen(PORT, ip, () => desktop.listen(47880, '127.0.0.1', () => {
    console.log('Bathroom Signal is listening on ' + ip + ':' + PORT);
    console.log('Open http://' + DESKTOP + ' to pair your phone. Keep the receiver running.');
    if (process.platform === 'win32' && require.main === module && !process.argv.includes('--no-browser')) {
      spawn('explorer.exe', ['http://' + DESKTOP], {stdio: 'ignore', detached: true}).unref();
    }
  }));
  return {phone, desktop, certificate: tls.cert};
}

if (require.main === module) start(address(), path.join(__dirname, '..', 'data'));
module.exports = { start };
