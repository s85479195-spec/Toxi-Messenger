#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
#
# Checks with FFmpeg's demuxer and decoders (not with Toxi's own reader) that the movies IsoMediaScrubberTest
# cleans still play. Test-only; needs ffmpeg and ffprobe on the PATH and runs Gradle once.
#
# 1. Runs IsoMediaScrubberTest with TOXI_ISO_MEDIA_OUT set, so that it keeps the cleaned copies of the
#    fixtures from make-fixtures.sh.
# 2. For every fixture, original against cleaned copy:
#    - ffprobe reads the copy without a warning, and finds the same picture and sound streams (codec, size,
#      pixel format, sample rate, channels, frames, duration); data streams (timecode, timed metadata) are
#      counted, they are what the scrubber removes;
#    - every packet of picture and sound is the same: `ffmpeg -c copy -f framemd5` lists size, timestamps
#      and MD5 of each packet;
#    - the copy decodes to the end without an error;
#    - the tags ffprobe still finds are written to the report.
#
#   flock <gradle lock> scripts/fixtures/iso-media/check-with-ffprobe.sh [report file]
set -euo pipefail

root=$(cd "$(dirname "$0")/../../.." && pwd)
fixtures=$root/domain/src/test/resources/metadata/iso
report=${1:-/dev/stdout}
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

(cd "$root" && TOXI_ISO_MEDIA_OUT="$out" ./gradlew --max-workers=2 :domain:testDebugUnitTest \
    --tests 'im.toxi.domain.metadata.IsoMediaScrubberTest' --rerun --console=plain -q)

streams() {
    ffprobe -v error -show_entries \
        stream=codec_type,codec_name,width,height,pix_fmt,sample_rate,channels,nb_frames,duration:stream_disposition=attached_pic \
        -of compact=p=0 "$1" | grep -v 'attached_pic=1' | grep -v 'codec_type=data' | sed 's/|disposition:attached_pic=0//'
}
others() { ffprobe -v error -show_entries stream=codec_type,codec_tag_string -of compact=p=0 "$1" | grep -c 'codec_type=data' || true; }
packets() { ffmpeg -v error -i "$1" -map '0:V?' -map '0:a?' -c copy -f framemd5 - | grep -v '^#software'; }

failed=0
{
    echo "# IsoMediaScrubber against FFmpeg: $(ffmpeg -hide_banner -version | head -1)"
    for original in "$fixtures"/*; do
        name=$(basename "$original")
        clean=$out/$name
        echo
        echo "## $name ($(stat -c %s "$original") bytes, cleaned $(stat -c %s "$clean") bytes)"
        warnings=$(ffprobe -v warning -show_format -show_streams "$clean" 2>&1 >/dev/null || true)
        if [ -n "$warnings" ]; then echo "FAIL ffprobe warns: $warnings"; failed=1; else echo "ok   ffprobe reads it without a warning"; fi
        if [ "$(streams "$original")" == "$(streams "$clean")" ]; then
            echo "ok   same picture and sound streams:"
            streams "$clean" | sed 's/^/       /'
        else
            echo "FAIL streams differ:"
            diff <(streams "$original") <(streams "$clean") | sed 's/^/       /' || true
            failed=1
        fi
        echo "     data streams (timecode, timed metadata): $(others "$original") before, $(others "$clean") after"
        count=$(packets "$clean" | grep -vc '^#' || true)
        if [ "$(packets "$original")" == "$(packets "$clean")" ]; then
            echo "ok   all $count packets identical (size, timestamps, MD5)"
        else
            echo "FAIL packets differ"
            failed=1
        fi
        errors=$(ffmpeg -v error -i "$clean" -map '0:V?' -map '0:a?' -f null - 2>&1 || echo "exit status $?")
        if [ -z "$errors" ]; then echo "ok   decodes to the end without an error"; else echo "FAIL decoding: $errors"; failed=1; fi
        echo "     tags before: $(ffprobe -v error -show_entries format_tags:stream_tags -of compact=p=0 "$original" | tr '\n' ' ')"
        echo "     tags after:  $(ffprobe -v error -show_entries format_tags:stream_tags -of compact=p=0 "$clean" | tr '\n' ' ')"
    done
    echo
    if [ "$failed" == 0 ]; then echo "RESULT: all checks passed"; else echo "RESULT: FAILED"; fi
} > "$report"
exit "$failed"
