# SyncScreen 0.2 (NeoForge 1.21.1) - not yet compiled or tested

## Build
JDK 21 + the NeoForge 1.21.1 MDK (ModDevGradle) from https://github.com/NeoForgeMDKs
Replace the MDK's `src` with this one, set `mod_id=syncscreen` in gradle.properties,
run `gradlew build` (`./gradlew build`). Jar is in build/libs.

## Install
Jar goes on the server and every player. Every player needs ffmpeg + ffprobe and yt-dlp
on PATH (plus Deno for YouTube).

## Use
Craft a Panel (8 iron ingots around 1 tinted glass) or take it from the
Functional Blocks creative tab. Right-click to open. Drag files onto the Playlist or
Images tab to upload (50 MB each, 1 GB total, stored in <world>/syncscreen_uploads).
Removing an entry does not delete the uploaded file; delete it from that folder.
Players cache downloads in syncscreen_cache.
