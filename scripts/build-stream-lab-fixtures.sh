#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dest="$root/android/app/build/generated/streamLabAssets/stream-lab"
mkdir -p "$dest"
# Generated test pattern and periodic beep: no third-party media.
ffmpeg -hide_banner -loglevel error -y -f lavfi -i 'testsrc2=size=1920x1080:rate=30:duration=12' \
  -an -c:v libx264 -threads 2 -preset fast -pix_fmt yuv420p -crf 27 -movflags +faststart "$dest/video.mp4"
ffmpeg -hide_banner -loglevel error -y -f lavfi -i 'sine=frequency=660:sample_rate=48000:duration=12' \
  -vn -af 'volume=0.25' -c:a aac -b:a 96k -movflags +faststart "$dest/audio.m4a"
python3 - "$dest" <<'PY'
import json, pathlib, subprocess, sys
d = pathlib.Path(sys.argv[1])
for name, kind in [('video.mp4', 'video'), ('audio.m4a', 'audio')]:
    p = d / name
    result = json.loads(subprocess.check_output(['ffprobe','-v','error','-show_streams','-show_format','-of','json',str(p)]))
    streams = result['streams']
    assert len(streams) == 1 and streams[0]['codec_type'] == kind, result
    assert abs(float(result['format']['duration'])-12) < 0.15, result
    if kind == 'video':
        assert (streams[0]['width'],streams[0]['height'],streams[0]['codec_name']) == (1920,1080,'h264')
    else:
        assert streams[0]['codec_name'] == 'aac'
    print(f"{name}: {kind}, {p.stat().st_size} bytes, {result['format']['duration']} s")
PY
# Unit-test-only indexed MP4s. Keep them outside the application's asset directories.
indexed="$root/android/app/build/generated/play03-tests"
mkdir -p "$indexed"
for size in 320x180 640x360; do
  ffmpeg -hide_banner -loglevel error -y -f lavfi -i "color=size=$size:rate=10:duration=12" \
    -an -c:v libx264 -threads 1 -g 20 -bf 0 -movflags +frag_keyframe+empty_moov+global_sidx "$indexed/$size.mp4"
done
