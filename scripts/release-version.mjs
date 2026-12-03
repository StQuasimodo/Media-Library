import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { compareVersions, nextVersion, parseVersion } from '../src/shared/version.mjs';

const root = fileURLToPath(new URL('../', import.meta.url));
const windowsManifest = 'package.json';
const tvManifest = 'android-tv/version.json';
const tvGradle = 'android-tv/app/build.gradle';

function git(...args) {
  return execFileSync('git', args, { cwd: root, encoding: 'utf8' }).trim();
}

function read(path, ref) {
  return ref ? git('show', `${ref}:${path}`) : readFileSync(resolve(root, path), 'utf8');
}

export function releaseVersion(platform, ref) {
  if (platform === 'windows') {
    const { version } = JSON.parse(read(windowsManifest, ref));
    parseVersion(version);
    return { version };
  }
  assert.equal(platform, 'tv', 'Platform must be windows or tv.');
  const gradle = read(tvGradle, ref);
  const minSdk = Number(/^\s*minSdk (\d+)\s*$/m.exec(gradle)?.[1]);
  assert.ok(Number.isSafeInteger(minSdk) && minSdk > 0, 'Invalid Android minSdk.');
  // Old tags and retained build commits predate the Android version manifest.
  const legacy = ref && !git('ls-tree', ref, '--', tvManifest);
  const identity = legacy ? {
    versionName: /^\s*versionName '([^']+)'\s*$/m.exec(gradle)?.[1],
    versionCode: Number(/^\s*versionCode (\d+)\s*$/m.exec(gradle)?.[1]),
  } : JSON.parse(read(tvManifest, ref));
  parseVersion(identity.versionName);
  assert.ok(Number.isInteger(identity.versionCode) && identity.versionCode > 0
    && identity.versionCode <= 2_100_000_000, 'Invalid Android versionCode.');
  return { version: identity.versionName, versionCode: identity.versionCode, minSdk, legacy: Boolean(legacy) };
}

export function versionFromTag(tag, platform) {
  const prefix = platform === 'tv' ? 'tv-v' : 'v';
  if (!tag.startsWith(prefix)) return null;
  const version = tag.slice(prefix.length);
  try {
    parseVersion(version);
    return version;
  } catch {
    return null;
  }
}

export function newestVersion(versions) {
  let newest = null;
  for (const version of versions) {
    try {
      parseVersion(version);
    } catch {
      continue;
    }
    if (!newest || compareVersions(version, newest) > 0) newest = version;
  }
  return newest;
}

export function githubRows(endpoint, selector = '.[]') {
  const response = execFileSync('gh', ['api', endpoint, '--paginate', '--jq', selector + '|@json'],
    { encoding: 'utf8', maxBuffer: 32 * 1024 * 1024 }).trim();
  return response ? response.split(/\r?\n/).map(line => JSON.parse(line)) : [];
}

export function latestPublishedRelease(releases, platform) {
  let latest = null;
  for (const release of releases) {
    if (release.draft) continue;
    const tag = release.tag_name;
    const version = versionFromTag(tag, platform);
    if (version && (!latest || compareVersions(version, latest.version) > 0)) latest = { tag, version };
  }
  return latest;
}

export function assertNewer(platform, candidate, previous, label) {
  assert.ok(compareVersions(candidate.version, previous.version) > 0,
    `${candidate.version} must be newer than ${label} (${previous.version}).`);
  if (platform === 'tv') {
    assert.ok(candidate.versionCode > previous.versionCode,
      `Android versionCode ${candidate.versionCode} must be greater than ${label} (${previous.versionCode}).`);
  }
}

function bump(platform, change, stage) {
  const previous = releaseVersion(platform);
  const version = nextVersion(previous.version, change, stage);
  if (platform === 'tv') {
    assert.notEqual(parseVersion(version).stage, 'stable', 'This repository currently distributes TV previews.');
    const code = previous.versionCode + 1;
    assert.ok(code <= 2_100_000_000, 'Android versionCode limit reached.');
    writeFileSync(resolve(root, tvManifest), JSON.stringify({ versionName: version, versionCode: code }, null, 2) + '\n');
    console.log(`tv: ${previous.version} → ${version}  (versionCode ${previous.versionCode} → ${code})`);
    return;
  }
  const path = resolve(root, windowsManifest);
  const manifest = JSON.parse(readFileSync(path, 'utf8'));
  manifest.version = version;
  writeFileSync(path, JSON.stringify(manifest, null, 2) + '\n');
  console.log(`windows: ${previous.version} → ${version}`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === resolve(process.argv[1])) {
  const [command, ...args] = process.argv.slice(2);
  if (command === 'bump' && args.length >= 1 && args.length <= 3) bump(...args);
  else if (command === 'read' && args.length >= 1 && args.length <= 2) console.log(JSON.stringify(releaseVersion(...args)));
  else if (command === 'latest') console.log(newestVersion(args) ?? '');
  else if (command === 'compare' && args.length === 2) console.log(compareVersions(...args));
  else throw new Error('Usage: release-version.mjs bump <windows|tv> [patch|minor|major|promote] [alpha|beta|rc|stable]');
}
