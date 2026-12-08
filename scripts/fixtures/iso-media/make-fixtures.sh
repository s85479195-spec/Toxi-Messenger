#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
#
# Writes the small real movies that IsoMediaScrubberTest cleans, with FFmpeg's own muxers and encoders, from
# FFmpeg's test pattern and a sine tone (nothing is downloaded). The metadata strings are the ones of
# domain/src/test/kotlin/metadata/Fixtures.kt. Made with FFmpeg 6.1.1 (libx264, native AAC); another version
# writes other bytes, the tests only rely on the structure.
#
#   scripts/fixtures/iso-media/make-fixtures.sh [output directory]
set -euo pipefail

root=$(cd "$(dirname "$0")/../../.." && pwd)
out=${1:-$root/domain/src/test/resources/metadata/iso}
mkdir -p "$out"

gps='+52.5200+013.4050/'
author='SECRET-AUTHOR-Erika-Mustermann'
device='SECRET-DEVICE-ToxiCam-9000'
comment='SECRET-COMMENT-shot-at-home'
when='2026-05-01T10:00:00Z'

ff() { ffmpeg -hide_banner -v error -y -threads 1 "$@"; }
video=(-f lavfi -i testsrc=size=64x48:rate=10:duration=0.5)
tone=(-f lavfi -i sine=frequency=440:sample_rate=8000:duration=0.5)
codecs=(-c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a aac -b:a 16k)

# MP4, index (moov) before the media data; ffmpeg writes title, artist and comment into udta/meta/ilst and the
# position into udta/loci, the date into mvhd, tkhd and mdhd.
ff "${video[@]}" "${tone[@]}" "${codecs[@]}" -movflags +faststart \
    -metadata title="$comment" -metadata artist="$author" -metadata comment="$comment" \
    -metadata location="$gps" -metadata creation_time="$when" "$out/faststart.mp4"

# QuickTime with Apple's metadata keys (udta/meta with keys and ilst), a timecode track that the video track
# references, and the index after the media data.
ff "${video[@]}" "${tone[@]}" "${codecs[@]}" -movflags use_metadata_tags -timecode 10:11:12:13 \
    -metadata com.apple.quicktime.location.ISO6709="$gps" -metadata com.apple.quicktime.make="$device" \
    -metadata com.apple.quicktime.author="$author" -metadata creation_time="$when" "$out/quicktime.mov"

# Fragmented MP4: empty moov, moof/traf/trun per keyframe, sidx in front, mfra at the end.
ff -f lavfi -i testsrc=size=64x48:rate=10:duration=1 -f lavfi -i sine=frequency=440:sample_rate=8000:duration=1 \
    "${codecs[@]}" -g 5 -movflags frag_keyframe+empty_moov+default_base_moof+global_sidx \
    -metadata title="$comment" -metadata artist="$author" -metadata location="$gps" \
    -metadata creation_time="$when" "$out/fragmented.mp4"

# M4A (iPod muxer) with title, artist and a cover picture in udta/meta/ilst/covr.
cover=$(mktemp --suffix=.png)
trap 'rm -f "$cover"' EXIT
ff -f lavfi -i testsrc=size=16x16:rate=1:duration=1 -frames:v 1 "$cover"
ff "${tone[@]}" -i "$cover" -map 0 -map 1 -c:a aac -b:a 16k -c:v copy -disposition:v attached_pic \
    -metadata title="$comment" -metadata artist="$author" -metadata creation_time="$when" -f ipod "$out/audio.m4a"

# 3GP with the 3GPP asset boxes (titl, auth, loci) in udta.
ff "${video[@]}" "${tone[@]}" "${codecs[@]}" -metadata title="$comment" -metadata author="$author" \
    -metadata location="$gps" -metadata creation_time="$when" "$out/video.3gp"

ls -l "$out"
