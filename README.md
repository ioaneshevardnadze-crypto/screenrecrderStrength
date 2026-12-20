# screenrecrderStrength (Fabric, Minecraft 1.21.11)

Press **F9** in game to start / stop recording (changeable in Controls).

Records into `.minecraft/screenrecrderStrength/<date>/`:
- `video.mp4`      full screen: world, hotbar, HUD, inventory, chat (exactly what you see)
- `game_audio.wav` what you hear: game sounds + Simple Voice Chat voices
- `mic.wav`        your own voice
- `final.mp4`      video + both audio tracks mixed
- `markers.txt`    timestamps of inventory open/close

## Requirements
1. Java 21, Fabric Loader 0.18.4+, Fabric API 0.141.1+1.21.11
2. **ffmpeg** installed and on PATH (or set `ffmpegPath` in config)
3. For game sounds: enable a loopback device in your OS
   - Windows: Sound settings > Recording > right click > Show disabled devices > enable **Stereo Mix**
   - Otherwise install VB-Cable / BlackHole (mac) / PulseAudio monitor (Linux) and put part of its name in `gameAudioDevice`

Config: `config/screenrecrderstrength.properties`

## Keeping your FPS high
Recording always costs something, but this mod keeps it small: the game thread only requests a copy of the frame,
all encoding runs on a background thread / in ffmpeg, and frames are dropped instead of slowing the game.
To make it even lighter:
- `videoEncoder=h264_nvenc` (NVIDIA) / `h264_amf` (AMD) / `h264_qsv` (Intel): encodes on the GPU, almost free for the CPU
- `downscale=2`: records at half width/height (4x fewer pixels)
- `fps=30` (or 24): record fewer frames per second

## Build
Install JDK 21, open a terminal in this folder, then:
- Windows: `gradlew.bat build`
- Mac/Linux: `./gradlew build`

Your mod is `build/libs/screenrecrderStrength-1.0.0.jar` (NOT the -sources jar). Put it in `.minecraft/mods/` together with Fabric API.
