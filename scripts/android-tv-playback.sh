#!/usr/bin/env bash
set -euo pipefail
case "$(adb get-serialno)" in emulator-*) ;; *) echo 'Disposable emulator required.' >&2; exit 1;; esac
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 22
out=.harness/tv-playback
mkdir -p "$out"
bash scripts/ensure-tv-fixture-server.sh
# Install this disposable guest's fixture before playback independently of reboot tests.
# Reapply only this disposable guest's fixture CA/hosts, never application TLS.
adb root
timeout 60s adb wait-for-device
adb remount
adb shell mount -o remount,rw /system
adb shell cat /system/etc/hosts > "$out/guest-hosts-before.txt"
ca_name=$(cat .harness/tv-fixture-private/ca-name.txt)
adb push .harness/tv-fixture-private/ca.pem "/system/etc/security/cacerts/$ca_name"
adb shell chmod 644 "/system/etc/security/cacerts/$ca_name"
adb pull /system/etc/hosts .harness/tv-fixture-private/playback-hosts-original
python3 - <<'PYHOSTS'
from pathlib import Path
root=Path('.harness/tv-fixture-private')
(root/'playback-hosts').write_text((root/'playback-hosts-original').read_text()+'\n10.0.2.2 api.tmdb.org api.themoviedb.org image.tmdb.org drive-pc.quark.cn drive.quark.cn pan.quark.cn\n')
PYHOSTS
adb push .harness/tv-fixture-private/playback-hosts /system/etc/hosts
adb shell chmod 644 /system/etc/hosts
adb shell cat /system/etc/hosts > "$out/guest-hosts-after.txt"
adb shell am force-stop io.mycinema.tv
adb shell run-as io.mycinema.tv rm -f files/tv-playback-report.json files/p01-playing.png files/p02-sources.png files/tv-quark-dav-report.json files/q01-quark-dav-playing.png files/q02-cloud-versions.png files/q03-cloud-hls-playing.png
adb shell run-as io.mycinema.tv rm -f files/tv-playback-load-report.json files/tv-stream-diagnostics.png
collect() {
  timeout 15s adb logcat -d > "$out/logcat.txt" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/tv-playback-report.json > "$out/report.json" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/p01-playing.png > "$out/p01-playing.png" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/p02-sources.png > "$out/p02-sources.png" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/tv-quark-dav-report.json > "$out/quark-dav-report.json" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/tv-playback-load-report.json > "$out/load-report.json" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/tv-stream-diagnostics.png > "$out/stream-diagnostics.png" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/q01-quark-dav-playing.png > "$out/q01-quark-dav-playing.png" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/q02-cloud-versions.png > "$out/q02-cloud-versions.png" || true
  timeout 10s adb exec-out run-as io.mycinema.tv cat files/q03-cloud-hls-playing.png > "$out/q03-cloud-hls-playing.png" || true
  for image in player-overlay.png player-video-only.png player-quality.png quark-scan.png quark-login-4x3.png q04-auto-subtitle.png q05-manual-subtitle.png q06-playback-options.png q07-subtitle-picker.png detail-playback.png next-episode-countdown.png playback-segment-skip.png playback-chapters-libvlc.png playback-chapters-mpv.png dual-0.png dual-1.png dual-2.png dual-3.png dual-failure.png subtitle-timing.png subtitle-appearance.png; do
    timeout 10s adb exec-out run-as io.mycinema.tv cat "files/$image" > "$out/$image" || true
  done
  # The following collection regression probes the PUBLIC TMDB endpoint first.
  # Restore routing and clear this process's DNS/TLS cache before that probe.
  timeout 10s adb push .harness/tv-fixture-private/playback-hosts-original /system/etc/hosts || true
  timeout 10s adb shell chmod 644 /system/etc/hosts || true
  timeout 10s adb shell rm -f "/system/etc/security/cacerts/$ca_name" || true
  timeout 10s adb shell am force-stop io.mycinema.tv || true
}
trap collect EXIT
load_exit=0
timeout 300s adb shell am instrument -w -e disposableEmulator true -e playbackLoad true -e buildRun "$GITHUB_RUN_ID" io.mycinema.tv.test/io.mycinema.tv.SmokeInstrumentation | tee "$out/load-instrumentation.txt" || load_exit=$?
timeout 520s adb shell am instrument -w -e disposableEmulator true -e playback true -e buildRun "$GITHUB_RUN_ID" io.mycinema.tv.test/io.mycinema.tv.SmokeInstrumentation | tee "$out/instrumentation.txt"
grep -q 'INSTRUMENTATION_RESULT: result=passed' "$out/instrumentation.txt"
collect
test "$load_exit" = 0
grep -q 'INSTRUMENTATION_RESULT: result=passed' "$out/load-instrumentation.txt"
python3 - <<'PY'
import json,os
report=json.load(open('.harness/tv-playback/report.json'))
assert report['result']=='passed' and report['apiLevel']==22
assert report['buildRun']==os.environ['GITHUB_RUN_ID']
assert report['dualSubtitleFourCombinationsVerified'] and report['detailPlaybackControlsVerified']
assert report['nextEpisodeCountdownVerified']
assert report['mpvNextEpisodeVerified'] and report['playbackSegmentsVerified']
assert report['dualEngineChaptersVerified']
assert report['quarkLoginQrFitsViewport'] and report['quarkLoginRemotePanAndReload']
assert report['independentSubtitleTimingVerified'] and report['subtitleAppearanceVerified']
assert report['quarkAutoSubtitleRendered'] and report['quarkManualSubtitleRendered']
assert report['externalDavSrtTrackVerified'] and report['subtitleCopiesRemovedOnExit']
assert report['styledPlaybackDialogsAndDpadVerified']
assert report['immersivePlayerOverlayVerified']
assert report['quarkScanVerified'] and report['quarkScanIncremental']['parsed']==4
bridge=json.load(open('.harness/tv-playback/quark-dav-report.json'))
assert bridge['result']=='passed' and bridge['buildRun']==os.environ['GITHUB_RUN_ID']
assert bridge['cloudBackupRestoredNativeResume']
assert bridge['cloudHlsNoInheritedChapters']
assert bridge['cloudPlaybackVerified'] and bridge['cloudHlsByteExactRenewal'] and bridge['cloudHlsSeekPauseResume'] and bridge['cloudOriginalProgressPreserved']
assert bridge['cloudHlsCacheEvictionReusesRoot'] and bridge['cloudHlsConcurrentExpirySingleRefresh']
assert bridge['cloudHlsByteExactDropAndExpiry'] and bridge['cloudHlsNativeDropAndExpiryVerified'] and bridge['cloudHlsBlockedManifestCancelled']
assert bridge['playerQualitySwitchVerified']
assert bridge['cloudHlsContinuousWallMs']>=90000 and bridge['cloudHlsContinuousAdvanceMs']>=85000 and bridge['cloudHlsContinuousDisplayedPictures']>0
load=json.load(open('.harness/tv-playback/load-report.json'))
assert load['result']=='passed' and load['apiLevel']==22 and load['buildRun']==os.environ['GITHUB_RUN_ID']
assert load['openAtSavedPosition']['verified'] and load['openAtSavedPosition']['firstTargetFramesMs']<8000
assert load['highBitrate1080p']['playbackQuality']=='continuous'
assert load['parallelDelayed1080p']['playbackQuality']=='continuous'
assert load['1080pStallReproduced'] and load['diagnosticDialogVerified']
assert load['hevcMain10Capability']['playbackQuality'] in ['continuous','stalled_or_dropped','no_frame']
PY
