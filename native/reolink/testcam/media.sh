#!/bin/sh
# Makes the stand-in camera's pictures and sound: a moving test card with a clock. media.sh <folder>
set -e
mkdir -p "$1"; cd "$1"
card() { echo "-f lavfi -i testsrc2=size=$1:rate=15:duration=8"; }
ffmpeg -y -loglevel error $(card 1920x1080) -c:v libx264 -profile:v main -bf 0 -g 30 -pix_fmt yuv420p -x264-params slices=1:sliced-threads=0:repeat-headers=1 -f h264 main.h264
ffmpeg -y -loglevel error $(card 1920x1080) -c:v libx265 -pix_fmt yuv420p -x265-params "bframes=0:keyint=30:slices=1:repeat-headers=1:log-level=error" -f hevc main.h265
ffmpeg -y -loglevel error $(card 640x360) -c:v libx264 -profile:v main -bf 0 -g 30 -pix_fmt yuv420p -x264-params slices=1:sliced-threads=0:repeat-headers=1 -f h264 sub.h264
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=440:sample_rate=16000:duration=8" -ac 1 -c:a aac -b:a 32k -f adts sound.aac
# What its memory card holds: the same card in other colors.
ffmpeg -y -loglevel error -f lavfi -i "testsrc2=size=640x360:rate=15:duration=8,negate" -c:v libx264 -profile:v main -bf 0 -g 30 -pix_fmt yuv420p -x264-params slices=1:sliced-threads=0:repeat-headers=1 -f h264 kept.h264
