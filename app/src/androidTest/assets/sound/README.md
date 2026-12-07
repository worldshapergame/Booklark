`tone-440hz-3s.mp3`: three seconds of a 440 Hz tone at half volume, 24 kHz mono MP3 at 48 kb/s (the kind of sound
online voices send), made for the tests with

    ffmpeg -f lavfi -i "sine=frequency=440:sample_rate=24000:duration=3" -af "volume=0.5" -ac 1 -ar 24000 \
      -c:a libmp3lame -b:a 48k -write_xing 0 -id3v2_version 0 -map_metadata -1 -fflags +bitexact tone-440hz-3s.mp3
