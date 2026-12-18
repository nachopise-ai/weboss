import { copyFileSync, mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const source = fileURLToPath(new URL('.', import.meta.url));
const output = resolve(process.argv[2] ?? resolve(source, 'dist'));
const fingerprints = (variable) => (process.env[variable] ?? '')
  .split(',')
  .map((value) => value.trim().toUpperCase())
  .filter(Boolean)
  .map((value) => {
    if (!/^(?:[0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(value)) {
      throw new Error(`${variable} requires a SHA-256 certificate fingerprint with colons`);
    }
    return value;
  });

const releasePackage = 'com.metrolist.music';
const debugPackage = 'com.metrolist.music.debug';
const releaseFingerprints = fingerprints('WEBOSS_FRIENDS_RELEASE_SHA256');
const debugFingerprints = fingerprints('WEBOSS_FRIENDS_DEBUG_SHA256');
const primaryPackage = releaseFingerprints.length || !debugFingerprints.length ? releasePackage : debugPackage;

const domains = [
  [releasePackage, releaseFingerprints],
  [debugPackage, debugFingerprints],
].filter(([, values]) => values.length).map(([name, values]) => ({
  relation: ['delegate_permission/common.handle_all_urls'],
  target: {
    namespace: 'android_app',
    package_name: name,
    sha256_cert_fingerprints: [...new Set(values)],
  },
}));

mkdirSync(resolve(output, '.well-known'), { recursive: true });
for (const resource of ['index.html', 'invite.js', 'style.css']) {
  copyFileSync(resolve(source, resource), resolve(output, resource));
}
writeFileSync(resolve(output, 'config.js'), `window.weBossPackage = ${JSON.stringify(primaryPackage)};\n`);
writeFileSync(resolve(output, '.well-known', 'assetlinks.json'), `${JSON.stringify(domains, null, 2)}\n`);
console.log(`Built WeBoss invitation page in ${output}`);
if (!domains.length) console.warn('No SHA-256 fingerprints supplied. The ID fallback works, but Android App Links will not verify.');
