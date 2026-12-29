---
name: claudedroid-video
description: Makes and edits videos on this phone (clips, photos, titles, captions, music, narration). Use it whenever the user asks for a video, reel, short, TikTok, slideshow, montage or intro, or to cut, join, caption, narrate or put music to one. También para "haceme un video", "editá este video", "poné subtítulos", "armá un reel".
---

# Videos on the phone

`video.py`, in this folder, turns a JSON list of scenes into an MP4. Use it instead of writing a renderer: it already deals with little memory, animated letters, phone frames, captions, music and volume. Write your own ffmpeg command only for what it cannot do.

## Steps

1. **Check**: `python ~/.claude/skills/claudedroid-video/video.py check`. If something is missing, it says what to install (`pkg install -y ffmpeg python python-numpy python-pillow`).
2. **Look at the material** before choosing. The `media` tools do it without ffmpeg: `look_at_video` shows frames with their times, `media_info` gives length and size. Pick the good moments; do not use a whole long clip.
3. **Write `video.json`** in the project's folder (or where the user said), and render a draft: `python .../video.py render video.json --draft`. It makes `<output>-draft.mp4`, half the size and much faster.
4. **Look at the draft** with `look_at_video`: text cut or over something important, black scenes, a dull start. Fix and repeat.
5. **Render** without `--draft`. It takes minutes on a phone: run it in the background and tell the user. Scenes that did not change are not made again.
6. **Finish** by writing the MP4's full path in your message: the app shows it with a player. Say in one line what you made and what can be changed.

Do not ask for what you can decide: make a first version and offer changes. Ask only when there is no idea at all of what the video is about.

## video.json

```json
{
  "output": "/sdcard/Claudedroid/videos/trip.mp4",
  "size": "9:16",
  "style": "vivid",
  "music": {"mood": "happy", "volume": 0.4},
  "scenes": [
    {"type": "text", "title": "Three days in *Bariloche*", "subtitle": "July", "duration": 2.5},
    {"type": "clip", "file": "lake.mp4", "start": 12, "duration": 4, "title": "The lake"},
    {"type": "image", "file": "hike.jpg", "duration": 3, "move": "in"},
    {"type": "clip", "file": "screen.mp4", "fit": "frame", "title": "The *route*", "voice": "voice1.wav"},
    {"type": "list", "title": "In *numbers*", "items": ["42 km|on foot", "3|summits", "0|blisters"], "duration": 4}
  ]
}
```

- `size`: `9:16` (TikTok, Reels, Shorts), `16:9` (YouTube), `1:1`, `4:5`. `quality`: `"720"` renders in about half the time. `fps`: 30; 24 looks like cinema, 60 is smoother but takes twice as long.
- `style`: `neon` (tech), `minimal` (sober), `cinema` (dark, golden), `pixel` (games), `vivid` (loud colors), `ocean` (calm, travel), `retro` (80s sun), `party` (birthdays), `paper` (school, notes). It sets the background, the letters, the frames and how things move.
- `transition`: `smooth` (the default: things come in and leave), `fade`, `flash`, `wipe` (a sheet of the style's color), `cut`.
- `logo`: a picture kept in the top right corner. `progress`: `true` for a bar at the bottom that fills as the video plays.
- `music`: a mood made here, free to publish (`electronic`, `happy`, `calm`, `epic`, `lofi`), or `{"file": "song.mp3"}`, with `volume` 0-1. Without `music`, only the clips' sound. The final volume is always set to -14 LUFS.
- Words between asterisks in a `title` stand out in the style's color; with none, the last word does. A line break is `\n`.
- Every scene: `type`, `duration` (seconds), `title`, `subtitle`, `place` of the title (`top`, `center`, `bottom`), `captions`, `voice` (a sound file that starts with the scene; the music goes down while it plays, and `duration` can be left out: it is the voice's and a little more), `say`: what the voice says, shown a phrase at a time, where each word lights up when it is said; it has its own place, never over a recording. With a voice made by `narrate` it is not needed: it is taken from the .json next to it, with the exact times; `"say": ""` hides it.
- `text`: big words over the background, and `picture`: an image over them, such as an icon.
- `list`: `items`, 1 to 8. `"4 GB|RAM"` is a card with a big number; without `|`, a point with a check. They come in one by one.
- `clip`: `file`, `start`, `speed` (0.25-8), `mute`, `volume`, `fit`: `blur` (whole, over itself blurred), `crop` (fills the screen), `frame` (inside a phone or a window: for screen recordings). A recording of the screen is shown whole: leave it like that. `focus`: `[x, y, zoom]`, from 0 to 1: after a second the camera goes to that part and the rest is cut. Only when the user asks for a zoom, and look at the draft to see that it goes to the right place.
- `image`: `file`, `fit` (`blur` or `crop`), `move`: `in`, `out`, `left`, `right`, `none`.

## What makes it good

- The first 2 seconds decide: start with the best image or the result, not with a logo.
- Scenes of 2 to 4 seconds; a title of 6 words or fewer. No emojis in the text: the letters used do not have them.
- One style for the whole video, and captions if someone talks.
- Mix the kinds of scene: two recordings in a row look the same; put a `text` or a `list` between them. Facts and numbers are for a `list`, not for a title.
- **Narration**: the `narrate` tool writes a WAV with the phone's own voice and says how long it lasts. One file per scene, and leave out its `duration`. Write as people talk: short sentences, with commas and full stops where one breathes; numbers and abbreviations as they are said ("four gigas", not "4 GB"). The user chooses the voice in the Videos screen; `list_voices` shows the others.
- **The user's own voice** is the most natural one: offer it if they say that the phone's sounds like a robot. Give them the sentences to read in one recording, with two seconds of silence between them, and write them in a file, one per line. `video.py voices recording.m4a texts.txt folder` cleans it and makes `s1.wav`, `s2.wav`... with their captions.
- Use only music and clips the user gave or the moods above.
- Publishing is up to the user: do not upload anything unless they ask.
