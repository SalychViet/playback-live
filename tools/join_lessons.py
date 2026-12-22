#!/usr/bin/env python3
"""Склеить уроки lessons/NN_*.mp4 в одно видео с заставками (номер и название урока, озвучены).
Результат: lessons/Playback_Live_все_уроки.mp4 и lessons/subs/all.srt."""
import os, re, subprocess, sys, tempfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lessons as L

OUT = L.OUT
FPS = L.FPS


def sh(*c):
    return subprocess.run(c, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)


def main():
    tmp = tempfile.mkdtemp(dir=OUT, prefix=".join")
    card_bin = os.path.join(tmp, "card")
    sh("swiftc", "-O", os.path.join(os.path.dirname(__file__), "card.swift"), "-o", card_bin)
    titles = {name: title for name, title, _, _ in L.LESSONS}
    files = sorted(f for f in os.listdir(OUT) if re.match(r"\d\d_.*\.mp4$", f))
    parts, subs, t = [], [], 0.0
    for f in files:
        name = f[:-4]
        num = int(name[:2])
        title = titles.get(name, name)
        png = os.path.join(tmp, f"c{num}.png")
        sh(card_bin, f"Урок {num}", title, png)
        aiff = os.path.join(tmp, f"c{num}.aiff")
        sh("say", "-v", L.VOICE, "-r", L.RATE, "-o", aiff, f"Урок {num}. {title}")
        cd = round((max(2.0, L.dur(aiff) + 0.8)) * FPS) / FPS
        card = os.path.join(tmp, f"c{num}.mp4")
        sh("ffmpeg", "-y", "-v", "error", "-loop", "1", "-framerate", str(FPS), "-i", png, "-i", aiff,
           "-af", f"adelay=300:all=1,apad=whole_dur={cd}", "-t", str(cd), "-frames:v", str(round(cd * FPS)),
           "-vf", "format=yuv420p", "-c:v", "libx264", "-crf", "20", "-c:a", "aac", "-b:a", "160k", "-ar", "48000", "-ac", "1", card)
        parts += [card, os.path.join(OUT, f)]
        t += cd
        srt = os.path.join(OUT, "subs", f"{name[:2]}.srt")
        if os.path.exists(srt):
            for block in open(srt).read().strip().split("\n\n"):
                lines = block.split("\n")
                a, b = lines[1].split(" --> ")
                def sec(s):
                    h, m, rest = s.split(":"); se, ms = rest.split(",")
                    return int(h) * 3600 + int(m) * 60 + int(se) + int(ms) / 1000
                subs.append((t + sec(a), t + sec(b), "\n".join(lines[2:])))
        t += L.dur(os.path.join(OUT, f))
    ins = sum((["-i", p] for p in parts), [])
    n = len(parts)
    filt = "".join(f"[{i}:v][{i}:a]" for i in range(n)) + f"concat=n={n}:v=1:a=1[v][a]"
    full = os.path.join(OUT, "Playback_Live_все_уроки.mp4")
    sh("ffmpeg", "-y", "-v", "error", *ins, "-filter_complex", filt, "-map", "[v]", "-map", "[a]",
       "-c:v", "libx264", "-crf", "21", "-preset", "medium", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", full)
    with open(os.path.join(OUT, "subs", "all.srt"), "w") as fsrt:
        for i, (a, b, text) in enumerate(subs):
            fsrt.write(f"{i + 1}\n{L.srt_time(a)} --> {L.srt_time(b)}\n{text}\n\n")
    subprocess.run(["rm", "-rf", tmp])
    print(f"{full}: {L.dur(full):.2f} с (ожидалось {t:.2f} с), уроков {len(files)}")


if __name__ == "__main__":
    main()
