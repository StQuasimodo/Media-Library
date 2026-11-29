/** Refuse reused or regressive versions before building a distributable. */
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { appendFileSync } from 'node:fs';
import { parseVersion } from '../src/shared/version.mjs';
import { assertNewer, githubRows, latestPublishedRelease, releaseVersion } from './release-version.mjs';

const platform = process.argv.includes('--tv') ? 'tv' : 'windows';
const candidate = releaseVersion(platform);
const { version } = candidate;
const stage = parseVersion(version).stage;
if (process.argv.includes('--preview')) assert.notEqual(stage, 'stable', 'Preview distribution requires a preview version.');
const gh = args => execFileSync('gh', args, { encoding: 'utf8' }).trim();
const repo = process.env.GITHUB_REPOSITORY || gh(['repo', 'view', '--json', 'nameWithOwner', '--jq', '.nameWithOwner']);
const tag = (platform === 'tv' ? 'tv-v' : 'v') + version;
const revision = process.env.RELEASE_REVISION || '';
const releases = githubRows(`repos/${repo}/releases?per_page=100`);

if (revision) {
  assert.equal(platform, 'windows', 'Only a Windows preview can have an authorized revision.');
  assert.match(revision, /^rev(?:[2-9]|[1-9]\d+)$/, 'Revision must be rev2 or higher.');
  assert.notEqual(stage, 'stable', 'Only an existing prerelease may have an authorized revision.');
  const release = releases.find(row => row.tag_name === tag && !row.draft && row.prerelease);
  assert.ok(release, 'Revision requires an existing published prerelease.');
  assert.ok(!release.assets.some(asset => asset.name === `BUILD-${revision}.json`), 'This revision was already published.');
  console.log(`[release] Authorized ${version} ${revision}; retaining the original tag and assets.`);
  process.exit(0);
}

const refs = JSON.parse(gh(['api', `repos/${repo}/git/matching-refs/tags/${tag}`]));
assert.ok(!refs.some(ref => ref.ref === `refs/tags/${tag}`), `Tag ${tag} already exists; use a new version.`);
assert.ok(!releases.some(row => row.tag_name === tag), `Release ${tag} already exists; use a new version.`);
const latest = latestPublishedRelease(releases, platform);
if (latest) {
  const previous = platform === 'tv' ? releaseVersion(platform, latest.tag) : latest;
  assert.equal(previous.version, latest.version, 'The last release tag and its application version differ.');
  assertNewer(platform, candidate, previous, latest.tag);
  const before = parseVersion(previous.version), after = parseVersion(version);
  assert.ok(before.major !== after.major || before.minor !== after.minor
    || before.patch !== after.patch || before.stage !== after.stage,
    'New packages in the same phase must advance X.Y.Z. Run the version bump command.');
}

if (platform === 'tv') {
  const name = `my-cinema-tv-${version}`;
  const source = process.env.GITHUB_SHA || execFileSync('git', ['rev-parse', 'HEAD'], { encoding: 'utf8' }).trim();
  const artifacts = githubRows(`repos/${repo}/actions/artifacts?name=${name}&per_page=100`, '.artifacts[]');
  assert.ok(artifacts.every(artifact => artifact.workflow_run?.head_sha === source),
    `An Actions package already used ${version} for different source. Bump the TV version.`);
}

if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `version=${version}\n`);
console.log(`[release] ${platform} ${version} (${tag}) is available.`);
