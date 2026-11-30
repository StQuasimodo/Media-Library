/** Publish only retained, verified TV APK bytes. Never rebuild, move a tag, or replace an asset. */
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { parseVersion } from '../src/shared/version.mjs';
import { assertNewer, githubRows, latestPublishedRelease, releaseVersion } from './release-version.mjs';

const gh=args=>execFileSync('gh',args,{encoding:'utf8'}).trim();
async function retryRead(read){let failure;for(let attempt=0;attempt<10;attempt++){try{return read();}catch(error){failure=error;if(attempt<9)await delay(1000);}}throw failure;}
const repo=process.env.GITHUB_REPOSITORY || 'StQuasimodo/Media-Library';
const runId=process.env.TV_BUILD_RUN,source=process.env.TV_BUILD_SOURCE;
assert.match(runId,/^[1-9][0-9]+$/);assert.match(source,/^[0-9a-f]{40}$/);
const run=JSON.parse(gh(['api',`repos/${repo}/actions/runs/${runId}`]));
assert.equal(run.status,'completed');assert.equal(run.conclusion,'success');assert.equal(run.head_sha,source);
assert.equal(run.path,'.github/workflows/android-tv.yml');
const jobs=JSON.parse(gh(['api',`repos/${repo}/actions/runs/${runId}/jobs`]));
const checks=jobs.jobs.flatMap(job=>job.steps);
for(const name of ['Build and lint native APK and separate instrumentation','Install, launch and exercise actual API 22'])
  assert.ok(checks.some(step=>step.name===name && step.conclusion==='success'),name);
assert.ok(checks.some(step=>['Verify API 21 minimum, v1 signature and universal Java APK','Verify API 21 minimum, v1 signature and ARMv7/x86 decoder'].includes(step.name)&&step.conclusion==='success'),'APK compatibility verification');
const output='.harness/tv-publish';mkdirSync(output,{recursive:true});
const identity=releaseVersion('tv',source);
const {version,versionCode}=identity;
assert.notEqual(parseVersion(version).stage,'stable');
gh(['run','download',runId,'--repo',repo,'--name',`my-cinema-tv-${version}`,'--dir',output]);
const build=JSON.parse(readFileSync(join(output,'BUILD.json'),'utf8'));
assert.equal(build.source,source);assert.equal(build.run,runId);assert.equal(build.version,version);
assert.equal(build.minSdk,identity.minSdk);
if(!identity.legacy || build.versionCode!==undefined)assert.equal(build.versionCode,versionCode);assert.equal(build.v1SignatureVerified,true);
if(versionCode>=8)assert.equal(build.pinnedSignerVerified,true,'New fixed-signature previews must pass the package signer gate.');
if(build.nativeLibraries){
  assert.deepEqual(build.nativeAbis,['armeabi-v7a','x86']);assert.equal(build.player,'LibVLC 3.7.7');
  const evidence=join(output,'evidence');
  gh(['run','download',runId,'--repo',repo,'--name','android-tv-api22-evidence','--dir',evidence]);
  const playback=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/report.json'),'utf8'));
  assert.equal(playback.result,'passed');assert.equal(playback.apiLevel,22);
  assert.ok(playback.decodedVideo>0&&playback.decodedAudio>0&&playback.displayedPictures>0,'Actual API22 playback must pass before distributing a decoder APK.');
  const code=versionCode;
  if(code>=34){
    const dav=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/quark-dav-report.json'),'utf8'));
    assert.equal(playback.immersivePlayerOverlayVerified,true);
    assert.equal(dav.playerQualitySwitchVerified,true);
  }
  if(code>=32){assert.equal(playback.quarkScanVerified,true);assert.equal(playback.quarkScanIncremental.parsed,4);}
  if(code>=5){const dav=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/quark-dav-report.json'),'utf8'));assert.equal(dav.result,'passed');assert.equal(dav.buildRun,runId);assert.equal(dav.actualLocalWebDavServer,true);}
  if(code>=6){const dav=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/quark-dav-report.json'),'utf8'));assert.equal(dav.localForwardingHops,1);assert.equal(dav.byteExactDropAndExpiryRecovery,true);assert.equal(dav.nativePlaybackAfterDropAndExpiry,true);assert.equal(dav.manualReconnectResumes,true);assert.ok(dav.continuousPlaybackWallMs>=90000);}
  if(code>=10){const remote=JSON.parse(readFileSync(join(evidence,'.harness/tv-remote/report.json'),'utf8'));assert.equal(remote.result,'passed');assert.equal(remote.buildRun,runId);assert.ok(remote.remoteKeyEvents>=30);assert.equal(remote.textInputUsedForQuickActions,false);assert.ok(remote.publicMirrorChecks.some(check=>check.signedManifestHttpsVerified),'At least one built-in mirror must serve an authenticated manifest over actual API22 HTTPS.');}
  if(code>=9){for(const [name,phase] of [['tv-features/report.json','full'],['tv-upgrade/upgrade.json','upgrade']]){const r=JSON.parse(readFileSync(join(evidence,'.harness',name),'utf8'));assert.equal(r.result,'passed');assert.equal(r.apiLevel,22);assert.equal(r.buildRun,runId);assert.equal(r.phase,phase);}}
  if(code>=20){
    const transfer=JSON.parse(readFileSync(join(evidence,'.harness/tv-features/desktop-transfer-report.json'),'utf8'));
    assert.equal(transfer.result,'passed');assert.equal(transfer.apiLevel,22);
    for(const check of ['actual Windows export recognized by the TV file reader','late media failure rolls collection, associations and progress back together','late cloud failure rolls all three databases back together','native confirmation completes the real asynchronous merge'])
      assert.ok(transfer.checks.includes(check),check);
  }
  if(code>=25){
    const load=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/load-report.json'),'utf8'));
    assert.equal(load.buildRun,runId);assert.equal(load.result,'passed');assert.equal(load.apiLevel,22);
    assert.equal(load.highBitrate1080p.playbackQuality,'continuous');
    if(code>=35){
      assert.equal(load.openAtSavedPosition.verified,true);
      assert.ok(load.openAtSavedPosition.firstTargetFramesMs<8000);
    }
    if(code>=26)assert.equal(load.parallelDelayed1080p.playbackQuality,'continuous');
    if(code>=28){
      assert.equal(load.shared12Mbps720p.playbackQuality,'continuous');
      assert.ok(load.shared12Mbps1080p.firstFrameMs>=0);
      assert.equal(load.shared12Mbps1080p.playbackQuality,'stalled_or_dropped');
    }
    assert.equal(load['1080pStallReproduced'],true);assert.equal(load.diagnosticDialogVerified,true);
    assert.ok(['continuous','stalled_or_dropped','no_frame'].includes(load.hevcMain10Capability.playbackQuality));
  }
  if(code>=29){
    assert.equal(build.dualSubtitlePlayer,'mpv-android 2024-11-16');
    const load=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/load-report.json'),'utf8'));
    assert.equal(load.shared12MbpsModerate1080p.playbackQuality,'continuous');
    assert.equal(playback.dualSubtitleFourCombinationsVerified,true);
    if(code>=30)assert.equal(playback.detailPlaybackControlsVerified,true);
    assert.equal(playback.buildRun,runId);
  }
  if(code>=7){const dav=JSON.parse(readFileSync(join(evidence,'.harness/tv-playback/quark-dav-report.json'),'utf8'));for(const check of ['boundedMultiSegmentByteExact','headWithoutUpstreamHead','suffixRangeByteExact','wrongInitialRangeRejected','concurrentExpirySingleRefresh','leaseApiCancellationVerified','playbackSessionRevoked','pausedReconnectPreserved','rapidReconnectVerified','endedReconnectRestarts','stoppedSessionCannotRestart'])assert.equal(dav[check],true,check);}
}else assert.equal(build.nativeLibraries,false);
if(version!=='0.1.0-alpha.1'){
  const signer=execFileSync('git',['show',`${source}:android-tv/development-signing.sha256`],{encoding:'utf8'}).trim();
  assert.equal(build.signerSha256,signer,'Retained APK must use the pinned development signer.');
}
const apk=`My-Cinema-TV-${build.version}-debug.apk`,tag=`tv-v${build.version}`;
const files=[apk,'BUILD.json','SHA256SUMS.txt'];
const digest=name=>createHash('sha256').update(readFileSync(join(output,name))).digest('hex');
assert.equal(digest(apk),build.sha256);assert.equal(readFileSync(join(output,apk)).length,build.bytes);
const lines=readFileSync(join(output,'SHA256SUMS.txt'),'utf8').trim().split(/\r?\n/);
const names=new Set();for(const line of lines){const match=/^([a-f0-9]{64})  (.+)$/.exec(line);assert.ok(match);assert.ok([apk,'BUILD.json'].includes(match[2]));assert.equal(digest(match[2]),match[1]);names.add(match[2]);}
assert.equal(names.size,2);
const refs=JSON.parse(gh(['api',`repos/${repo}/git/matching-refs/tags/${tag}`]));
const original=refs.find(ref=>ref.ref===`refs/tags/${tag}`);if(original)assert.equal(original.object.sha,source);
const releases=githubRows(`repos/${repo}/releases?per_page=100`);
const latest=latestPublishedRelease(releases,'tv');
if(latest && latest.tag!==tag){
  const previous=releaseVersion('tv',latest.tag);
  assert.equal(previous.version,latest.version);
  assertNewer('tv',identity,previous,latest.tag);
}
let release=releases.find(release=>release.tag_name===tag);
if(release){assert.ok(release.draft || (release.prerelease && release.assets.length===3));if(release.draft)assert.equal(release.target_commitish,source);}
const notes=join(output,'release-notes.md');
const currentNotes=readFileSync('docs/TV-RELEASE-NOTES.md','utf8').split(/(?=^# My Cinema TV )/m)
  .find(section=>section.split(/\r?\n/,1)[0].split('（',1)[0].trim()===`# My Cinema TV ${build.version}`);
assert.ok(currentNotes,'Release notes must describe the retained APK version.');
writeFileSync(notes,currentNotes.trim()+`\n\n构建源码：${source}。\n原始构建：https://github.com/${repo}/actions/runs/${runId}\n`);
if(!release){gh(['release','create',tag,'--repo',repo,'--target',source,'--title',`My Cinema TV ${build.version}（Android 5.1 开发预览）`,'--prerelease','--draft','--notes-file',notes]);
  release=await retryRead(()=>{const created=JSON.parse(gh(['api',`repos/${repo}/releases?per_page=100`])).find(release=>release.tag_name===tag);assert.ok(created);return created;});}
assert.ok(release);
for(const name of files){const existing=release.assets.find(asset=>asset.name===name);if(existing)assert.equal(existing.digest,`sha256:${digest(name)}`);
  else {assert.ok(release.draft,'Published releases must not be amended by this script.');gh(['release','upload',tag,'--repo',repo,join(output,name)]);}}
if(release.draft)gh(['release','edit',tag,'--repo',repo,'--draft=false','--prerelease','--latest=false']);
await retryRead(()=>{const published=JSON.parse(gh(['api',`repos/${repo}/releases/tags/${tag}`]));assert.equal(published.draft,false);assert.equal(published.prerelease,true);
  for(const name of files){const asset=published.assets.find(asset=>asset.name===name);assert.ok(asset);assert.equal(asset.digest,`sha256:${digest(name)}`);}
  assert.equal(JSON.parse(gh(['api',`repos/${repo}/git/ref/tags/${tag}`])).object.sha,source);});
console.log(`Published ${tag}: retained APK ${build.sha256} from verified run ${runId}.`);
