#!/usr/bin/env bash
set -euo pipefail
root=.harness/tv-fixture-private
cat > "$root/sample.srt" <<'SUBTITLE'
1
00:00:00,000 --> 00:02:55,000
My Cinema controlled playback test
SUBTITLE
cat > "$root/second.srt" <<'SUBTITLE'
1
00:00:00,000 --> 00:02:55,000
副字幕测试 / SECONDARY EMBEDDED TEST
SUBTITLE
cat > "$root/chapters.ffmetadata" <<'CHAPTERS'
;FFMETADATA1
[CHAPTER]
TIMEBASE=1/1000
START=0
END=32000
title=序幕
[CHAPTER]
TIMEBASE=1/1000
START=32000
END=90000
title=第一幕
[CHAPTER]
TIMEBASE=1/1000
START=90000
END=155000
title=第二幕
[CHAPTER]
TIMEBASE=1/1000
START=155000
END=180000
title=尾声
CHAPTERS
ffmpeg -hide_banner -loglevel error -y -f lavfi -i 'testsrc2=size=1920x1080:rate=15' -f lavfi -i 'sine=frequency=440:sample_rate=48000' -f lavfi -i 'sine=frequency=880:sample_rate=48000' -i "$root/sample.srt" -i "$root/second.srt" -f ffmetadata -i "$root/chapters.ffmetadata" -t 180 -map 0:v -map 1:a -map 2:a -map 3:s -map 4:s -map_chapters 5 -c:v libx264 -profile:v baseline -pix_fmt yuv420p -preset ultrafast -crf 34 -c:a aac -b:a 64k -c:s mov_text -metadata:s:a:0 language=eng -metadata:s:a:1 language=zho -metadata:s:s:0 language=eng -metadata:s:s:1 language=zho -movflags +faststart "$root/sample.mp4"

# Separate synthetic static fMP4 HLS VOD; no account or real movie is involved.
mkdir -p "$root/cloud"
ffmpeg -hide_banner -loglevel error -y -i "$root/sample.mp4" -map 0:v:0 -map 0:a:0 -map_chapters -1 -c copy -f hls -hls_playlist_type vod -hls_time 6 -hls_segment_type fmp4 -hls_fmp4_init_filename init.mp4 -hls_segment_filename "$root/cloud/segment-%03d.m4s" "$root/cloud/media.m3u8"
