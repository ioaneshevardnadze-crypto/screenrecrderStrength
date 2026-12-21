# StrengthClipper (Fabric, Minecraft 1.21.11)

Red **S** button on the main menu (next to Mods) and on the pause menu opens the mod menu:
- start / stop recording
- video FPS: 30 / 60 / 80 / 100
- Clipper ON / OFF
- two sections: Videos (long recordings) and Medal Clips (clipper), click a video to play it

## Keys (changeable in Controls)
- **F9** start / stop recording
- **F6 / F7 / F8** save the last **15 / 30 / 60 seconds** as a clip (Clipper must be ON)

## Folders (.minecraft/StrengthClipper/)
- `Videos/` the long recordings (F9), plus `.markers.txt` with inventory open/close times
- `Medal Clips/` everything saved with the clipper (F6/F7/F8)
- `_buffer/` temporary files (cleaned automatically)

The S menu has the same two sections on the right: **Videos** and **Medal Clips**.

## Requirements
Java 21, Fabric Loader 0.18.4+, Fabric API 0.141.1+1.21.11, **ffmpeg** on PATH.
Game sounds need a loopback device (Windows "Stereo Mix" or VB-Cable, see config `gameAudioDevice`).

## Keeping FPS high
Config `config/strengthclipper.properties`:
- `videoEncoder=h264_nvenc` / `h264_amf` / `h264_qsv` (GPU encoding)
- `downscale=2` (half resolution)
- Clipper ON encodes all the time, so use a GPU encoder or leave it OFF when you do not need it.
