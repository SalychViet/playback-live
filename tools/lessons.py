#!/usr/bin/env python3
"""
Видеоуроки Playback Live: запись экрана телефона (adb screenrecord) + озвучка (macOS say, голос Milena).

Каждый шаг урока: сначала озвучка → её длина; затем запись экрана ровно на эту длину,
действие в приложении включается служебным интентом. Шаги склеиваются: видео и аудио
урока получаются одной длины (проверяется в конце).

Запуск:  python3 tools/lessons.py [номер урока ...]      (без номеров — все)
Нужно:   телефон по adb, установленная debug-сборка, ffmpeg, голос Milena.
Результат в lessons/:  NN_название.mp4 (видео со звуком), video/NN.mp4 (без звука),
                       audio/NN.m4a (озвучка), subs/NN.srt (субтитры).
"""
import math
import os
import shutil
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "lessons")
WORK = os.path.join(OUT, ".work")
ADB = os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")
DEVICE = os.environ.get("DEVICE") or next((l.split()[0] for l in subprocess.run(
    [ADB, "devices"], stdout=subprocess.PIPE, text=True).stdout.splitlines()[1:] if l.endswith("device")), "")
ACT = "com.salych.playback/.MainActivity"
VOICE, RATE = "Milena", "185"
TAIL = 0.6          # пауза после фразы, сек
LEAD = 0.6          # сколько отрезать в начале записи шага (запуск записи)
FPS = 30

# Действие — список интентов: ("tab", 1), ("play", 0), ("ui", "scene:0") и т. п.
LESSONS = [
    ("01_obzor", "Обзор приложения", [], [
        ([("ui", "close"), ("tab", 0)],
         "Это Playback Live — приложение для живых выступлений под фонограмму. Оно играет стемы песни через звуковую карту, с метрономом и в наушники."),
        ([], "Сверху четыре вкладки: LIVE, STAGE, PLAYLIST и настройки."),
        ([], "LIVE — рабочий стол. Столбцы — треки, строки — песни, внизу микшер. Здесь вы собираете песни из аудиофайлов."),
        ([("tab", 1)], "STAGE — экран для сцены. Крупные кнопки, волна играющей песни и управление по тактам."),
        ([("tab", 2)], "PLAYLIST — порядок песен на концерт."),
        ([("tab", 3)], "Настройки — звуковая карта, маршрутизация, метроном и проверка надёжности звука."),
        ([("tab", 0)], "Красная кнопка слева вверху — общий стоп. В следующих уроках разберём каждый экран."),
    ]),
    ("02_live", "Экран LIVE", [("tab", 0), ("scenew", 108)], [
        ([], "На экране LIVE каждый столбец — это трек: например микс, бас, вокал. Каждая строка — сцена, то есть песня."),
        ([], "Чтобы добавить звук, нажмите на пустую клетку с плюсом и выберите аудиофайл. Можно выбрать сразу несколько — они лягут в соседние треки."),
        ([("play", 0)], "Кнопка с треугольником в колонке сцен запускает песню: все её клипы играют вместе, метроном идёт в темпе песни."),
        ([("scenew", 250)], "Колонку сцен можно растянуть: потяните ручку со стрелками влево, и названия песен станут видны целиком."),
        ([("scenew", 108)], "Внизу микшер. Фейдер — громкость, ползунок над ним — панорама. M глушит трек, S оставляет только его, CUE отправляет трек в наушники."),
        ([("ui", "scene:0")], "Нажмите на название песни, чтобы открыть её настройки: название, артист, темп, варпинг аудио, тональность и размер такта."),
        ([("ui", "trim:0")], "Отсюда же открывается редактор клипов: флажки начала и конца, громкость каждого трека и зум для точной подстройки."),
        ([("ui", "close"), ("stop", True)], "Красная кнопка стоп останавливает песню с коротким затуханием."),
    ]),
    ("03_stage", "Экран STAGE: волна, такты, локаторы, пауза", [("tab", 1), ("clearloc", True)], [
        ([("play", 0)], "STAGE — экран для выступления. Вверху играющая песня, время и волна с номерами тактов."),
        ([], "Белая линия — текущее место, сыгранная часть волны зелёная. Кнопками минус и плюс меняется, сколько тактов видно."),
        ([("addloc", 8), ("addloc", 16)], "Жёлтые флажки — локаторы, как в Ableton. Кнопка плюс ЛОК ставит локатор на ближайший такт. Долгое нажатие на флажок — переименовать или удалить."),
        ([("seekbar", 16)], "Нажмите на локатор или на нужный такт на волне — переход случится ровно на начале следующего такта, ритм не собьётся."),
        ([], "Кнопки со стрелкой и единицей сдвигают на такт назад или вперёд, а кнопки с чертой — к соседнему локатору."),
        ([("pause", True)], "Пауза тоже срабатывает на начале такта. Пока ждёт — кнопка мигает."),
        ([("pause", True)], "Кнопка Далее продолжает песню с того же такта."),
        ([], "Ниже — кнопки всех песен плейлиста. Нажмите любую, чтобы запустить её с начала, а кнопка NEXT включает следующую."),
        ([("stop", True), ("clearloc", True)], "Стоп — остановить всё."),
    ]),
    ("04_playlist", "Плейлист", [("tab", 2), ("ui", "list")], [
        ([], "Во вкладке PLAYLIST — порядок песен на концерт. Именно в этом порядке песни стоят на экране STAGE."),
        ([], "Тяните за три полоски слева, чтобы поменять порядок. Зелёный треугольник запускает песню, крестик убирает её из плейлиста."),
        ([], "Кнопки сверху сохраняют плейлист, загружают сохранённый или начинают новый."),
        ([("ui", "search")], "Во вкладке SEARCH песни ищутся по первой букве названия или по артисту. Нажмите на песню — она добавится в конец плейлиста."),
        ([("ui", "list")], "Если плейлист пуст, на экране STAGE показываются все песни по порядку из LIVE."),
    ]),
    ("05_warping", "Варпинг: темп и тональность. Звук песни", [("tab", 0), ("ui", "close"), ("scenew", 108)], [
        ([("play", 4)], "Варпинг — это смена темпа песни без смены тона и смена тональности без смены темпа. Покажем на песне Last Christmas."),
        ([("ui", "scene:4")], "Нажмите на название песни в колонке сцен — откроются её настройки. Нам нужны блоки Темп сцены и Варпинг аудио."),
        ([], "Переключатель Темп включён — значит, аудио следует за темпом сцены. Исходный темп — это темп, в котором записан файл. У этой песни сто двадцать два."),
        ([("bpm", 128, 4)], "Поднимем темп сцены до ста двадцати восьми. Приложение пересчитывает аудио заранее, прямо во время игры. Прогресс виден внизу блока."),
        ([], "Когда пересчёт готов, песня сама переходит на новый темп с того же места, и метроном вместе с ней. Скорость — сто пять процентов."),
        ([("transpose", 2, 4)], "Тональность меняется кнопками плюс и минус, по полутону. Поднимем на два полутона — темп при этом не меняется."),
        ([], "Если скорость сильно отличается от исходной — меньше семидесяти пяти или больше ста пятидесяти процентов, — появится предупреждение: возможны искажения звука."),
        ([], "Чтобы вернуть как было, нажмите на цифру тональности — она сбросится в ноль. А если аудио должно играть как записано, выключите переключатель Темп."),
        ([("ui", "trim:4")], "Теперь о звуке песни. В редакторе клипов у каждого трека свой регулятор громкости — от минус тридцати до плюс двенадцати децибел."),
        ([], "Здесь же флажки начала и конца. Если включить СИНХРО, флажки и громкость двигаются сразу на всех треках сцены."),
        ([("ui", "close")], "Общую громкость трека, панораму, кнопки M, S и CUE задаёт микшер внизу экрана LIVE. Громкость клика — в канале CLICK справа."),
        ([("tab", 3)], "А выход звука, буфер и маршрутизация — в настройках, о них следующий урок. Совет для концерта: если слышны щелчки, увеличьте буфер."),
        ([("stop", True), ("tab", 0)], "Варпинг готов к сцене. Удачных выступлений!"),
    ]),
    ("06_nastroiki", "Настройки и звуковая карта", [("tab", 3), ("ui", "scroll:0")], [
        ([], "В настройках сверху выбирается выход звука. В режиме Авто приложение само берёт USB-карту, если она подключена."),
        ([], "Блок Надёжность звука считает пропуски звука. Если что-то не так, кнопка Отчёт о карте соберёт всё о карте и телефоне в файл, который можно отправить."),
        ([], "Тест выходов подаёт короткие сигналы в каждый выход карты — так проверяют, где мастер, а где наушники."),
        ([("ui", "scroll:1500")], "Режим каналов карты. Индексный подходит большинству карт. Прямой USB работает с картой напрямую, в обход Android, — например с Traktor Audio 2: мастер на выходах 1-2, наушники на 3-4."),
        ([], "Буфер — запас звука. Если слышны щелчки и пропуски, увеличьте буфер."),
        ([("ui", "scroll:2400")], "Маршрутизация: каждый трек, метроном и CUE можно отправить на свой выход карты. Например, клик и подсказки — только в наушники, музыку — в зал."),
        ([("ui", "scroll:4500")], "Ниже — метроном с отсчётом перед песней, синхронизация с Ableton Link и остановка после окончания песни."),
        ([("ui", "scroll:0"), ("tab", 0)], "На этом всё. Удачных выступлений!"),
    ]),
]


def sh(*cmd, check=True, quiet=True):
    return subprocess.run(cmd, check=check, stdout=subprocess.PIPE if quiet else None, stderr=subprocess.PIPE if quiet else None, text=True)


def adb(*args, check=True):
    return sh(ADB, "-s", DEVICE, *args, check=check)


def act(kind, val):
    extra = {
        "tab": ["--ei", "debug_tab", str(val)],
        "play": ["--ei", "debug_play", str(val)],
        "stop": ["--ez", "debug_stop", "true"],
        "pause": ["--ez", "debug_pause", "true"],
        "seekbar": ["--ei", "debug_seekbar", str(val)],
        "addloc": ["--ei", "debug_addloc", str(val)],
        "clearloc": ["--ez", "debug_clearloc", "true"],
        "scenew": ["--ef", "debug_scenew", str(val)],
        "ui": ["--es", "debug_ui", str(val)],
        "bpm": ["--ef", "debug_bpm", str(val[0]), "--ei", "debug_scene", str(val[1])] if isinstance(val, tuple) else [],
        "transpose": ["--ei", "debug_transpose", str(val[0]), "--ei", "debug_scene", str(val[1])] if isinstance(val, tuple) else [],
    }[kind]
    adb("shell", "am", "start", "-n", ACT, *extra, check=False)


def dur(path):
    return float(sh("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path).stdout.strip())


def srt_time(t):
    ms = int(round(t * 1000))
    return "%02d:%02d:%02d,%03d" % (ms // 3600000, ms // 60000 % 60, ms // 1000 % 60, ms % 1000)


def restore_library(backup):
    """Остановить приложение, вернуть library.json из копии и запустить снова."""
    if os.path.getsize(backup) < 10:
        return
    adb("shell", "am", "force-stop", "com.salych.playback", check=False)
    with open(backup, "rb") as f:
        subprocess.run([ADB, "-s", DEVICE, "exec-in", "run-as", "com.salych.playback", "sh", "-c", "cat > files/library.json"],
                       stdin=f, check=True)
    adb("shell", "am", "start", "-n", ACT, check=False)
    time.sleep(2)


def make_lesson(idx):
    name, title, setup, steps = LESSONS[idx]
    wd = os.path.join(WORK, name)
    shutil.rmtree(wd, ignore_errors=True)
    os.makedirs(wd)
    print(f"== {name}: {title}")
    # 1) озвучка шагов
    lens = []
    for i, (_, text) in enumerate(steps):
        aiff = os.path.join(wd, f"a{i}.aiff")
        wav = os.path.join(wd, f"a{i}.wav")
        sh("say", "-v", VOICE, "-r", RATE, "-o", aiff, text)
        speech = dur(aiff)
        total = round((speech + TAIL) * FPS) / FPS   # целое число кадров — видео и звук совпадут точно
        sh("ffmpeg", "-y", "-v", "error", "-i", aiff, "-af", f"apad=whole_dur={total}", "-ar", "48000", "-ac", "1", "-t", str(total), wav)
        lens.append(total)
    # 2) копия библиотеки: урок может менять песни (темп, локаторы) — после записи вернём как было
    backup = os.path.join(wd, "library.json")
    with open(backup, "w") as f:
        f.write(adb("shell", "run-as", "com.salych.playback", "cat", "files/library.json").stdout)
    # подготовка экрана
    sh(ADB, "-s", DEVICE, "shell", "am", "start", "-n", ACT, check=False)
    time.sleep(1.5)
    for k, v in setup:
        act(k, v)
        time.sleep(0.4)
    time.sleep(1.0)
    # 3) запись экрана по шагам
    for i, (actions, text) in enumerate(steps):
        need = lens[i] + LEAD + 0.6
        remote = f"/sdcard/pl_step{i}.mp4"
        rec = subprocess.Popen([ADB, "-s", DEVICE, "shell", "screenrecord", "--bit-rate", "8000000",
                                "--time-limit", str(math.ceil(need)), remote],
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(LEAD - 0.2)
        for a in actions:
            act(a[0], a[1] if len(a) == 2 else tuple(a[1:]))
        rec.wait()
        time.sleep(0.3)
        raw = os.path.join(wd, f"raw{i}.mp4")
        adb("pull", remote, raw)
        adb("shell", "rm", remote, check=False)
        # ровно длина озвучки: отрезаем начало, последний кадр держим, если записи не хватило
        sh("ffmpeg", "-y", "-v", "error", "-ss", str(LEAD - 0.3), "-i", raw,
           # телефон не пишет кадры, пока экран не меняется: держим последний кадр и берём ровно нужное число кадров
           "-vf", f"tpad=stop_mode=clone:stop_duration=30,fps={FPS},scale=720:-2,format=yuv420p",
           "-frames:v", str(round(lens[i] * FPS)), "-an", "-c:v", "libx264", "-preset", "medium", "-crf", "20",
           os.path.join(wd, f"v{i}.mp4"))
        print(f"  шаг {i + 1}/{len(steps)}: {lens[i]:.2f} с")
    restore_library(backup)
    # 4) склейка
    with open(os.path.join(wd, "v.txt"), "w") as f:
        f.writelines(f"file 'v{i}.mp4'\n" for i in range(len(steps)))
    with open(os.path.join(wd, "a.txt"), "w") as f:
        f.writelines(f"file 'a{i}.wav'\n" for i in range(len(steps)))
    for d in ("video", "audio", "subs"):
        os.makedirs(os.path.join(OUT, d), exist_ok=True)
    num = name[:2]
    v_out = os.path.join(OUT, "video", f"{num}.mp4")
    a_out = os.path.join(OUT, "audio", f"{num}.m4a")
    sh("ffmpeg", "-y", "-v", "error", "-f", "concat", "-safe", "0", "-i", os.path.join(wd, "v.txt"), "-c", "copy", v_out)
    sh("ffmpeg", "-y", "-v", "error", "-f", "concat", "-safe", "0", "-i", os.path.join(wd, "a.txt"),
       "-c:a", "aac", "-b:a", "160k", "-ar", "48000", a_out)
    full = os.path.join(OUT, f"{name}.mp4")
    sh("ffmpeg", "-y", "-v", "error", "-i", v_out, "-i", a_out, "-c:v", "copy", "-c:a", "copy", "-shortest", "-movflags", "+faststart", full)
    # субтитры
    t = 0.0
    with open(os.path.join(OUT, "subs", f"{num}.srt"), "w") as f:
        for i, (_, text) in enumerate(steps):
            f.write(f"{i + 1}\n{srt_time(t)} --> {srt_time(t + lens[i] - TAIL + 0.2)}\n{text}\n\n")
            t += lens[i]
    dv, da, df = dur(v_out), dur(a_out), dur(full)
    print(f"  итог: видео {dv:.2f} с, аудио {da:.2f} с, вместе {df:.2f} с, сумма шагов {sum(lens):.2f} с")
    return name, dv, da


def main():
    nums = [l[0][:2] for l in LESSONS]
    want = [nums.index("%02d" % int(x)) for x in sys.argv[1:]] or range(len(LESSONS))
    res = [make_lesson(i) for i in want]
    print("\nГотово:")
    for name, dv, da in res:
        print(f"  {name}: видео {dv:.2f} с · аудио {da:.2f} с · разница {abs(dv - da) * 1000:.0f} мс")


if __name__ == "__main__":
    main()
