# SPDX-License-Identifier: GPL-3.0-or-later
# PDF-инструкции Playback Live: установка и руководство, RU и EN.
#   python3 docs/build_docs.py  ->  docs/out/Playback_Live_{Install,Manual}_{RU,EN}.pdf
# Скриншоты — docs/shots/*.png (снимки экрана телефона 1080×2400). PDF печатает headless Chrome.
import base64
import io
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SHOTS = os.path.join(HERE, "shots")
OUT = os.path.join(HERE, "out")
VERSION = "0.2"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
SOURCE = "github.com/SalychViet/playback-live"


def img(name, crop=None, w=None):
    """Скриншот как data-URI JPEG (уменьшенный). crop=(y0, y1) в долях высоты."""
    path = os.path.join(SHOTS, name + ".png")
    vf = []
    if crop:
        vf.append(f"crop=iw:ih*{crop[1] - crop[0]}:0:ih*{crop[0]}")
    vf.append("scale=540:-2")
    jpg = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-vf", ",".join(vf), "-q:v", "4", "-f", "mjpeg", "-"],
                         capture_output=True, check=True).stdout
    style = f' style="width:{w}"' if w else ""
    return f'<img class="shot" src="data:image/jpeg;base64,{base64.b64encode(jpg).decode()}"{style}>'


CSS = """
@page { size: A4; margin: 0; }
* { box-sizing: border-box; }
body { margin: 0; font-family: -apple-system, "Helvetica Neue", Arial, sans-serif; color: #1d2024; font-size: 10.5pt; line-height: 1.45;
  -webkit-print-color-adjust: exact; print-color-adjust: exact; }
.page { width: 210mm; height: 297mm; padding: 14mm 15mm 13mm; position: relative; overflow: hidden; page-break-after: always; counter-increment: pg; }
.page::after { content: attr(data-foot); position: absolute; bottom: 7mm; left: 15mm; font-size: 8pt; color: #9aa0a6; }
.page::before { content: counter(pg); position: absolute; bottom: 7mm; right: 15mm; font-size: 8pt; color: #9aa0a6; }
.cover::before, .cover::after { content: none; }
.cover { padding: 0; background: linear-gradient(165deg, #23262b, #0f1012); color: #fff; display: flex; flex-direction: column;
  align-items: center; justify-content: center; text-align: center; }
.brand { letter-spacing: 6px; font-size: 13pt; color: #ffb020; font-weight: 700; }
.cover h1 { font-size: 40pt; margin: 4mm 0 2mm; letter-spacing: 1px; }
.cover .sub { font-size: 14pt; color: #b9bec5; margin-bottom: 10mm; }
.cover .shots { display: flex; gap: 6mm; justify-content: center; }
.cover .shots img { width: 46mm; border-radius: 4mm; box-shadow: 0 4mm 12mm rgba(0,0,0,.6); }
.cover .foot { margin-top: 10mm; color: #8d939a; font-size: 9.5pt; }
h2 { font-size: 18pt; margin: 0 0 4mm; display: flex; align-items: center; gap: 3mm; }
.sn { display: inline-flex; width: 9.5mm; height: 9.5mm; border-radius: 50%; background: #ff8a00; color: #fff; font-size: 12pt;
  align-items: center; justify-content: center; flex: none; }
h4 { font-size: 11.5pt; margin: 4mm 0 1.5mm; }
p { margin: 0 0 2.4mm; }
.lead { font-size: 11pt; color: #33383e; }
.row { display: grid; grid-template-columns: 50mm 1fr; gap: 7mm; align-items: start; margin-bottom: 4mm; }
.row.two { grid-template-columns: 1fr 1fr; }
.shot { width: 100%; border-radius: 3mm; box-shadow: 0 1mm 4mm rgba(0,0,0,.25); display: block; }
ul, ol { margin: 0 0 2.5mm; padding-left: 5mm; }
li { margin-bottom: 1.2mm; }
.note { border-radius: 2mm; padding: 2.4mm 3.4mm; margin: 2.5mm 0; font-size: 10pt; border-left: 1.4mm solid; }
.tip { background: #eef7ff; border-color: #29b6ff; }
.warn { background: #fff3e8; border-color: #ff6a00; }
.ok { background: #f1f8ee; border-color: #2fbf5b; }
table { width: 100%; border-collapse: collapse; margin: 2mm 0 3mm; font-size: 9.8pt; }
th, td { border-bottom: 0.3mm solid #d9dde2; padding: 1.8mm 2mm; text-align: left; vertical-align: top; }
th { background: #f2f3f5; }
.kbd { display: inline-block; background: #2a2d33; color: #fff; border-radius: 1.2mm; padding: 0 1.6mm; font-size: 9pt; font-weight: 600; }
.steps { display: grid; grid-template-columns: repeat(3, 1fr); gap: 4mm; margin: 3mm 0; }
.step { background: #f4f5f6; border-radius: 3mm; padding: 3mm; }
.step b.n { display: inline-flex; width: 7mm; height: 7mm; border-radius: 50%; background: #1d2024; color: #fff; align-items: center;
  justify-content: center; margin-bottom: 1.5mm; }
.small { font-size: 9pt; color: #5d636b; }
"""

T = {
    "ru": {
        "foot_install": "Playback Live · установка", "foot_manual": "Playback Live · руководство",
        "tip": "Совет", "warn": "Важно", "ok": "Проверьте",
    },
    "en": {
        "foot_install": "Playback Live · installation", "foot_manual": "Playback Live · user guide",
        "tip": "Tip", "warn": "Important", "ok": "Check",
    },
}


def note(lc, text, kind="tip"):
    return f'<div class="note {kind}"><b>{T[lc][kind]}.</b> {text}</div>'


def page(body, foot, cls=""):
    return f'<section class="page {cls}" data-foot="{foot}">{body}</section>'


def cover(title, sub, shots, foot):
    pics = "".join(img(s) for s in shots)
    return (f'<section class="page cover"><div class="brand">SALYCH MUSIC</div><h1>{title}</h1><div class="sub">{sub}</div>'
            f'<div class="shots">{pics}</div><div class="foot">{foot}</div></section>')


def table(head, rows):
    h = "".join(f"<th>{x}</th>" for x in head)
    r = "".join("<tr>" + "".join(f"<td>{c}</td>" for c in row) + "</tr>" for row in rows)
    return f"<table><tr>{h}</tr>{r}</table>"


# ------------------------------------------------------------------ установка

def install(lc):
    ru = lc == "ru"
    f = T[lc]["foot_install"]
    try_apk, full_apk = f"Playback_Live_TRY_{VERSION}.apk", f"Playback_Live_{VERSION}.apk"
    P = [cover("Playback Live", "Установка на Android" if ru else "Installing on Android", ["live", "stage"],
               (f"Версия {VERSION} · Android 10 и новее · около 5 минут" if ru else f"Version {VERSION} · Android 10 or newer · about 5 minutes"))]
    if ru:
        P.append(page(f'''
<h2><span class="sn">1</span>Что нужно</h2>
{table(["", ""], [
    ["Телефон или планшет", "Android <b>10</b> или новее"],
    ["Файл", f"<b>{try_apk}</b> — пробная версия, до 5 песен, без ограничения по времени<br><b>{full_apk}</b> — полная версия, без ограничений"],
    ["Место", "около <b>100 МБ</b> для приложения и сколько нужно для ваших песен"],
    ["Звуковая карта", "необязательно: приложение играет и через динамик или наушники телефона. Для сцены — USB-карта и переходник USB-C (OTG)"],
])}
<h2><span class="sn">2</span>Установите APK</h2>
<div class="steps">
  <div class="step"><b class="n">1</b><br>Коснитесь файла APK в чате Telegram — он скачается и откроется.</div>
  <div class="step"><b class="n">2</b><br>Android спросит, можно ли Telegram устанавливать приложения: <b>Настройки</b> → включите <b>«Разрешить из этого источника»</b> → назад.</div>
  <div class="step"><b class="n">3</b><br>Нажмите <b>«Установить»</b>, затем <b>«Открыть»</b>.</div>
</div>
{note(lc, "Если появится Google Play Защита: <b>«Подробнее» → «Всё равно установить»</b>. Приложение распространяется не через Google Play, поэтому Android его не знает — это нормально.", "ok")}
{note(lc, "<b>Xiaomi (MIUI / HyperOS):</b> разрешение можно включить вручную: Настройки → Приложения → Разрешения → Установка неизвестных приложений → Telegram.")}
<h2><span class="sn">3</span>TRY и полная версия</h2>
<p>Это <b>два отдельных приложения</b>: «Playback Live TRY» и «Playback Live». Их можно поставить рядом. Песни из TRY в полную версию сами не переходят — добавьте их заново (это быстро: аудиофайлы остаются на телефоне).</p>
<p>В TRY работают все функции, но можно добавить не больше <b>5 песен</b>. Срок не ограничен.</p>
<h2><span class="sn">4</span>Обновление</h2>
<p>Новую версию ставьте <b>поверх старой</b> — просто откройте новый APK и нажмите «Обновить». Песни, плейлисты и настройки сохранятся.</p>
{note(lc, "Не удаляйте приложение перед обновлением: при удалении Android стирает песни, плейлисты и настройки приложения.", "warn")}
''', f))
        P.append(page(f'''
<h2><span class="sn">5</span>Подключите звуковую карту</h2>
<div class="row"><div>{img("set1")}</div><div>
<ol>
<li>Подключите USB-карту к телефону через переходник USB-C (OTG). Карте с внешним питанием так проще; карта с питанием от USB может требовать хороший переходник.</li>
<li>Если Android спросит, каким приложением открывать устройство, выберите <b>Playback Live</b>.</li>
<li>Откройте вкладку <span class="kbd">⚙</span>. В блоке <b>Звуковая карта</b> режим <b>Авто</b> сам берёт USB-карту. Строка «Открыто: …» показывает, сколько выходов найдено.</li>
<li>Нажмите кнопки в блоке <b>Тест выходов</b>: короткий сигнал прозвучит в выбранной паре выходов — так видно, где зал, а где наушники.</li>
</ol>
{note(lc, "Карта с 4 выходами (например Traktor Audio 2): если звук с выходов 3-4 слышен и на 1-2 (или наоборот), выберите <b>Режим каналов карты → Прямой USB</b>. Приложение будет передавать звук в карту само, минуя Android: мастер на выходах 1-2, наушники на 3-4.")}
</div></div>
<h2><span class="sn">6</span>Если что-то не так</h2>
{table(["Что видите", "Что делать"], [
    ["«Приложение не установлено»", "Файл скачался не полностью — скачайте ещё раз. Или стоит версия с другой подписью: удалите её и поставьте заново."],
    ["Карта не видна", "Проверьте переходник OTG и питание карты, нажмите «Обновить список». Без карты звук идёт в динамик телефона."],
    ["Звук 3-4 слышен и на 1-2", "Режим каналов карты → Прямой USB. Проверьте тестом выходов."],
    ["Щелчки и пропуски звука", "Увеличьте <b>Буфер</b> в настройках (80 или 160 мс). Блок «Надёжность звука» считает сбои."],
    ["Нужна помощь", "Кнопка <b>Отчёт о карте</b> в настройках собирает данные о карте и телефоне в файл — пришлите его автору в боте командой /support."],
])}
<p class="small">Playback Live {VERSION} · © 2026 Salavat (SALYCH MUSIC) · свободная программа под GNU GPL v3 · исходный код: {SOURCE}<br>
Ableton Link — товарный знак Ableton AG; Playback Live не связан с Ableton.</p>
''', f))
    else:
        P.append(page(f'''
<h2><span class="sn">1</span>What you need</h2>
{table(["", ""], [
    ["Phone or tablet", "Android <b>10</b> or newer"],
    ["File", f"<b>{try_apk}</b> — trial, up to 5 songs, no time limit<br><b>{full_apk}</b> — full version, no limits"],
    ["Space", "about <b>100 MB</b> for the app plus whatever your songs need"],
    ["Audio interface", "optional: the app plays through the phone speaker or headphones too. On stage — a USB audio interface and a USB-C (OTG) adapter"],
])}
<h2><span class="sn">2</span>Install the APK</h2>
<div class="steps">
  <div class="step"><b class="n">1</b><br>Tap the APK file in the Telegram chat — it downloads and opens.</div>
  <div class="step"><b class="n">2</b><br>Android asks whether Telegram may install apps: <b>Settings</b> → turn on <b>“Allow from this source”</b> → back.</div>
  <div class="step"><b class="n">3</b><br>Tap <b>“Install”</b>, then <b>“Open”</b>.</div>
</div>
{note(lc, "If Google Play Protect appears: <b>“More details” → “Install anyway”</b>. The app is not distributed through Google Play, so Android does not know it — that is normal.", "ok")}
{note(lc, "<b>Xiaomi (MIUI / HyperOS):</b> you can enable it by hand: Settings → Apps → Permissions → Install unknown apps → Telegram.")}
<h2><span class="sn">3</span>TRY and the full version</h2>
<p>These are <b>two separate apps</b>: “Playback Live TRY” and “Playback Live”. They can be installed side by side. Songs from TRY do not move to the full version by themselves — add them again (it is quick: the audio files stay on the phone).</p>
<p>TRY has every feature, but you can add up to <b>5 songs</b>. There is no time limit.</p>
<h2><span class="sn">4</span>Updates</h2>
<p>Install a new version <b>over the old one</b> — open the new APK and tap “Update”. Songs, playlists and settings are kept.</p>
{note(lc, "Do not uninstall the app before updating: uninstalling makes Android erase the app’s songs, playlists and settings.", "warn")}
''', f))
        P.append(page(f'''
<h2><span class="sn">5</span>Connect your audio interface</h2>
<div class="row"><div>{img("set1")}</div><div>
<ol>
<li>Connect the USB interface to the phone with a USB-C (OTG) adapter. An interface with its own power supply is easiest; a bus-powered one may need a good adapter.</li>
<li>If Android asks which app should open the device, choose <b>Playback Live</b>.</li>
<li>Open the <span class="kbd">⚙</span> tab. In <b>Sound card</b> the <b>Auto</b> mode picks the USB interface by itself. The “Opened: …” line shows how many outputs were found.</li>
<li>Use the buttons in <b>Output test</b>: a short beep plays on the chosen output pair — so you know which is the room and which is the headphones.</li>
</ol>
{note(lc, "4-output interface (e.g. Traktor Audio 2): if the sound of outputs 3-4 is also heard on 1-2 (or the other way round), choose <b>Card channel mode → Direct USB</b>. The app then feeds the interface itself, bypassing Android: master on outputs 1-2, headphones on 3-4.")}
</div></div>
<h2><span class="sn">6</span>Troubleshooting</h2>
{table(["What you see", "What to do"], [
    ["“App not installed”", "The file was not fully downloaded — download it again. Or a version with another signature is installed: uninstall it and install again."],
    ["The interface is not found", "Check the OTG adapter and the interface power, tap “Refresh list”. Without an interface the sound goes to the phone speaker."],
    ["Sound of 3-4 is also heard on 1-2", "Card channel mode → Direct USB. Check with the output test."],
    ["Clicks and dropouts", "Increase the <b>Buffer</b> in the settings (80 or 160 ms). The “Audio reliability” block counts dropouts."],
    ["Need help", "The <b>Card report</b> button in the settings collects data about the interface and the phone into a file — send it to the author in the bot with /support."],
])}
<p class="small">Playback Live {VERSION} · © 2026 Salavat (SALYCH MUSIC) · free software under the GNU GPL v3 · source code: {SOURCE}<br>
Ableton Link is a trademark of Ableton AG; Playback Live is not affiliated with Ableton.</p>
''', f))
    return P


# ------------------------------------------------------------------ руководство

def manual(lc):
    ru = lc == "ru"
    f = T[lc]["foot_manual"]
    P = [cover("Playback Live", "Руководство пользователя" if ru else "User guide", ["live_play", "stage", "set3"],
               (f"Версия {VERSION} · фонограммы на сцене с Android" if ru else f"Version {VERSION} · backing tracks on stage from Android"))]
    if ru:
        P.append(page(f'''
<h2><span class="sn">1</span>Что это</h2>
<p class="lead">Playback Live — приложение для живых выступлений под фонограмму. Оно играет <b>стемы</b> песни (отдельные дорожки: микс, бас, вокал, клик…) через звуковую карту: музыку — в зал, метроном и подсказки — в наушники.</p>
<div class="row"><div>{img("live")}</div><div>
<h4>Четыре вкладки</h4>
<ul>
<li><b>LIVE</b> — рабочий стол: столбцы — треки, строки — песни (сцены), внизу микшер. Здесь вы собираете песни.</li>
<li><b>STAGE</b> — экран для сцены: крупные кнопки, волна играющей песни, переходы и пауза по тактам, локаторы.</li>
<li><b>PLAYLIST</b> — порядок песен на концерт.</li>
<li><span class="kbd">⚙</span> — звуковая карта, маршрутизация выходов, буфер, метроном, Ableton Link.</li>
</ul>
<p>Красная кнопка <b>■</b> слева вверху — общий стоп с коротким затуханием. Рядом — строка состояния: что играет, время, темп и размер.</p>
{note(lc, "Видеоуроки приходят вместе с приложением в Telegram-боте — в них всё то же самое показано на телефоне.")}
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">2</span>Экран LIVE: собираем песню</h2>
<div class="row"><div>{img("live_play")}</div><div>
<ul>
<li>Каждый <b>столбец</b> — трек (Mix, Bass, Other, Voc…), каждая <b>строка</b> — сцена, то есть песня.</li>
<li>Нажмите на пустую клетку с <b>+</b> и выберите аудиофайл. Можно выбрать сразу несколько — они лягут в соседние треки той же сцены.</li>
<li>Кнопка <b>▶</b> в колонке сцен запускает песню: все её клипы играют вместе, метроном идёт в темпе песни.</li>
<li>Колонку сцен можно растянуть: потяните ручку <b>⟷</b> влево — названия песен станут видны целиком.</li>
</ul>
<h4>Микшер</h4>
<ul>
<li>Фейдер — громкость трека, ползунок над ним — панорама.</li>
<li><b>M</b> глушит трек, <b>S</b> оставляет только его, <b>CUE</b> отправляет трек в наушники.</li>
<li>Канал <b>CLICK</b> справа — громкость и включение метронома.</li>
</ul>
</div></div>
<div class="row"><div>{img("live_wide")}</div><div>
{note(lc, "Переименовывать песни и менять их темп можно в любой момент — даже во время игры другой песни.")}
{note(lc, "В пробной версии (TRY) можно добавить до 5 песен. Счётчик виден на кнопке «+ Сцена».", "ok")}
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">3</span>Настройки песни и редактор клипов</h2>
<div class="row two"><div>{img("scene")}</div><div>{img("trim")}</div></div>
<div class="row two"><div>
<h4>Сцена / песня</h4>
<p>Нажмите на название песни в колонке сцен. Здесь название, артист, <b>темп сцены</b>, <b>варпинг аудио</b>, тональность и размер такта. Кнопка <b>TAP</b> — задать темп постукиванием.</p>
</div><div>
<h4>Клипы: начало, конец, громкость</h4>
<p>Флажки начала и конца у каждого трека, громкость клипа от −30 до +12 дБ, зум и точные сдвиги (±0,01…1 с). <b>СИНХРО</b> двигает флажки и громкость сразу на всех треках сцены.</p>
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">4</span>Варпинг: темп и тональность</h2>
<p class="lead">Варпинг меняет темп песни без смены тона и тональность без смены темпа.</p>
<ol>
<li>Откройте настройки песни. Переключатель <b>ТЕМП: ВКЛ</b> — аудио следует за темпом сцены.</li>
<li><b>Исходный темп</b> — темп, в котором записан файл. Укажите его точно (кнопки ± или TAP).</li>
<li>Измените <b>Темп сцены</b>. Приложение пересчитывает аудио заранее, прямо во время игры; прогресс виден внизу блока.</li>
<li>Когда пересчёт готов, песня сама переходит на новый темп с того же места, метроном вместе с ней.</li>
<li><b>Тональность</b> меняется кнопками ± по полутону. Нажмите на цифру — сброс в 0.</li>
</ol>
{note(lc, "Если скорость меньше 75 % или больше 150 % от исходной, появится предупреждение: возможны искажения звука.", "warn")}
{note(lc, "Чтобы аудио играло как записано, выключите переключатель ТЕМП — метроном будет идти в темпе сцены, а файл без изменений.")}
<h2 style="margin-top:8mm"><span class="sn">5</span>Плейлист</h2>
<div class="row two"><div>{img("playlist", (0, 0.62), "80%")}</div><div>{img("search", (0, 0.62), "80%")}</div></div>
<ul>
<li>Тяните за <b>≡</b>, чтобы поменять порядок. <b>▶</b> запускает песню, <b>✕</b> убирает из плейлиста. Кнопки сверху: сохранить, загрузить, новый.</li>
<li>Во вкладке <b>SEARCH</b> песни ищутся по первой букве названия или по артисту. Касание добавляет песню в конец плейлиста.</li>
<li>Если плейлист пуст, на STAGE показываются все песни по порядку из LIVE.</li>
</ul>
''', f))
        P.append(page(f'''
<h2><span class="sn">6</span>Экран STAGE</h2>
<div class="row"><div>{img("stage")}</div><div>
<ul>
<li>Вверху — играющая песня, время (прошло / осталось) и <b>волна</b> с номерами тактов. Белая линия — текущее место, сыгранная часть зелёная. <b>−/+</b> меняют, сколько тактов видно.</li>
<li><b>Локаторы</b> (жёлтые флажки), как в Ableton: <b>+ЛОК</b> ставит локатор на ближайший такт. Долгое нажатие на флажок — переименовать, перенести на курсор или удалить.</li>
<li>Нажмите на локатор или на такт на волне — переход случится <b>ровно на начале следующего такта</b>, ритм не собьётся. Пока переход ждёт, на волне видна синяя пунктирная линия.</li>
<li><b>◀ 1</b> / <b>1 ▶</b> — на такт назад или вперёд, <b>|◀</b> / <b>▶|</b> — к соседнему локатору.</li>
</ul>
</div></div>
<div class="row"><div>{img("stage_pause")}</div><div>
<h4>Пауза по тактам</h4>
<p>Кнопка <b>❚❚</b> останавливает песню на начале такта (пока ждёт — мигает). <b>▶ ДАЛЕЕ</b> продолжает с того же такта. Если песня остановлена, можно выбрать такт на волне и нажать <b>▶ ОТСЮДА</b>.</p>
<h4>Песни концерта</h4>
<p><b>STOP</b> — остановить всё, <b>NEXT</b> — следующая песня плейлиста. Ниже — кнопки всех песен: касание запускает песню с начала.</p>
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">7</span>Настройки: звук и выходы</h2>
<div class="row"><div>{img("set2")}</div><div>
<ul>
<li><b>Звуковая карта</b>: Авто берёт USB-карту, если она подключена, иначе динамик телефона.</li>
<li><b>Надёжность звука</b> считает пропуски. <b>Отчёт о карте</b> собирает данные о карте и телефоне в файл, который можно отправить автору.</li>
<li><b>Тест выходов</b> подаёт короткий сигнал в выбранную пару выходов.</li>
<li><b>Режим каналов карты</b>: появляется для карт с 4 и более выходами. <i>Индексный</i> подходит большинству карт, <i>Quad</i> и <i>Quad DSP</i> — другие способы раскладки каналов. Если звук с выходов 3-4 слышен и на 1-2 — <i>Прямой USB</i>: приложение передаёт звук в карту само, минуя Android (так работает Traktor Audio 2: мастер 1-2, наушники 3-4).</li>
<li><b>Буфер</b> — запас звука. Слышны щелчки — увеличьте.</li>
</ul>
</div></div>
<div class="row"><div>{img("set3")}</div><div>
<h4>Маршрутизация</h4>
<p>Каждый трек, <b>метроном</b> и <b>CUE</b> можно отправить на свою пару выходов. Например: музыка — в зал (1-2), клик и подсказки — только в наушники (3-4). Можно выбрать и моно-выход: 1 или 2 отдельно.</p>
<p>Таблица <b>Выходы карты</b> показывает, что звучит в каждом выходе. Красным отмечено то, для чего на карте нет выхода, — такие треки играют в 1-2.</p>
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">8</span>Метроном, Link и воспроизведение</h2>
<div class="row"><div>{img("set4")}</div><div>
<ul>
<li><b>Метроном ON</b> — клик звучит всю песню; OFF — только отсчёт перед песней.</li>
<li><b>Отсчёт перед песней</b>: нет, 1, 2 или 4 такта. Темп и размер берутся из песни.</li>
<li><b>Ableton Link</b> синхронизирует темп и такт с Ableton Live и другими Link-приложениями в той же сети Wi-Fi.</li>
<li><b>Стоп после сцены</b> — когда все клипы песни доиграли, всё останавливается, клик тоже.</li>
<li><b>Не гасить экран</b>, пока приложение открыто.</li>
</ul>
</div></div>
<h4>Перед концертом</h4>
<ol>
<li>Подключите карту, проверьте <b>Тест выходов</b> и маршрутизацию.</li>
<li>Соберите плейлист и пройдите каждую песню на STAGE.</li>
<li>Включите режим «Не беспокоить» и авиарежим (если не нужен Link) — уведомления не прервут звук.</li>
<li>Поставьте буфер с запасом (80 мс) и посмотрите, что «Надёжность звука» показывает «Сбоев нет».</li>
</ol>
<p class="small">Playback Live {VERSION} · © 2026 Salavat (SALYCH MUSIC) · свободная программа под GNU GPL v3 · исходный код: {SOURCE}<br>
Ableton Link — товарный знак Ableton AG; Playback Live не связан с Ableton.</p>
''', f))
    else:
        P.append(page(f'''
<h2><span class="sn">1</span>What it is</h2>
<p class="lead">Playback Live is an app for live shows with backing tracks. It plays the <b>stems</b> of a song (separate tracks: mix, bass, vocals, click…) through your audio interface: music to the room, metronome and cues to the headphones.</p>
<div class="row"><div>{img("live")}</div><div>
<h4>Four tabs</h4>
<ul>
<li><b>LIVE</b> — the desk: columns are tracks, rows are songs (scenes), the mixer is at the bottom. You build songs here.</li>
<li><b>STAGE</b> — the stage screen: big buttons, the waveform of the playing song, bar-quantized jumps and pause, locators.</li>
<li><b>PLAYLIST</b> — the order of songs for the show.</li>
<li><span class="kbd">⚙</span> — audio interface, output routing, buffer, metronome, Ableton Link.</li>
</ul>
<p>The red <b>■</b> button at the top left is the global stop with a short fade. Next to it is the status line: what is playing, time, tempo and signature.</p>
{note(lc, "The video lessons come with the app in the Telegram bot — they show all of this on a phone (in Russian).")}
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">2</span>The LIVE screen: building a song</h2>
<div class="row"><div>{img("live_play")}</div><div>
<ul>
<li>Every <b>column</b> is a track (Mix, Bass, Other, Voc…), every <b>row</b> is a scene, that is, a song.</li>
<li>Tap an empty cell with <b>+</b> and choose an audio file. You can choose several at once — they go to the neighbouring tracks of the same scene.</li>
<li>The <b>▶</b> button in the scene column starts the song: all its clips play together, the metronome follows the song tempo.</li>
<li>The scene column can be widened: drag the <b>⟷</b> handle to the left and the song titles become fully visible.</li>
</ul>
<h4>Mixer</h4>
<ul>
<li>The fader is the track volume, the slider above it is the pan.</li>
<li><b>M</b> mutes the track, <b>S</b> solos it, <b>CUE</b> sends the track to the headphones.</li>
<li>The <b>CLICK</b> channel on the right is the metronome volume and on/off.</li>
</ul>
</div></div>
<div class="row"><div>{img("live_wide")}</div><div>
{note(lc, "You can rename songs and change their tempo at any time — even while another song is playing.")}
{note(lc, "The trial version (TRY) lets you add up to 5 songs. The counter is shown on the “+ Сцена” (add scene) button.", "ok")}
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">3</span>Song settings and the clip editor</h2>
<div class="row two"><div>{img("scene")}</div><div>{img("trim")}</div></div>
<div class="row two"><div>
<h4>Scene / song</h4>
<p>Tap the song title in the scene column. Here are the title, artist, <b>scene tempo</b>, <b>audio warping</b>, key and time signature. The <b>TAP</b> button sets the tempo by tapping.</p>
</div><div>
<h4>Clips: start, end, volume</h4>
<p>Start and end flags for every track, clip volume from −30 to +12 dB, zoom and fine nudges (±0.01…1 s). <b>SYNC</b> moves the flags and volume on all tracks of the scene at once.</p>
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">4</span>Warping: tempo and key</h2>
<p class="lead">Warping changes the song tempo without changing the pitch, and the key without changing the tempo.</p>
<ol>
<li>Open the song settings. The <b>TEMPO: ON</b> switch makes the audio follow the scene tempo.</li>
<li><b>Original tempo</b> is the tempo the file was recorded in. Set it exactly (± buttons or TAP).</li>
<li>Change the <b>scene tempo</b>. The app renders the audio in advance, right while playing; the progress is shown at the bottom of the block.</li>
<li>When rendering is done, the song switches to the new tempo from the same place, and the metronome with it.</li>
<li>The <b>key</b> changes with the ± buttons in semitones. Tap the number to reset to 0.</li>
</ol>
{note(lc, "If the speed is below 75 % or above 150 % of the original, a warning appears: the sound may have artifacts.", "warn")}
{note(lc, "To play the audio as recorded, turn the TEMPO switch off — the metronome follows the scene tempo and the file stays untouched.")}
<h2 style="margin-top:8mm"><span class="sn">5</span>Playlist</h2>
<div class="row two"><div>{img("playlist", (0, 0.62), "80%")}</div><div>{img("search", (0, 0.62), "80%")}</div></div>
<ul>
<li>Drag <b>≡</b> to reorder. <b>▶</b> starts the song, <b>✕</b> removes it from the playlist. Buttons at the top: save, load, new.</li>
<li>In the <b>SEARCH</b> tab songs are found by the first letter of the title or by artist. A tap adds the song to the end of the playlist.</li>
<li>If the playlist is empty, STAGE shows all songs in the LIVE order.</li>
</ul>
''', f))
        P.append(page(f'''
<h2><span class="sn">6</span>The STAGE screen</h2>
<div class="row"><div>{img("stage")}</div><div>
<ul>
<li>At the top: the playing song, the time (elapsed / remaining) and the <b>waveform</b> with bar numbers. The white line is the current position, the played part is green. <b>−/+</b> change how many bars are visible.</li>
<li><b>Locators</b> (yellow flags), like in Ableton: <b>+LOC</b> puts a locator on the nearest bar. Long-press a flag to rename it, move it to the cursor or delete it.</li>
<li>Tap a locator or a bar on the waveform — the jump happens <b>exactly at the start of the next bar</b>, the groove is kept. While the jump waits, a dashed blue line is shown.</li>
<li><b>◀ 1</b> / <b>1 ▶</b> — one bar back or forward, <b>|◀</b> / <b>▶|</b> — to the neighbouring locator.</li>
</ul>
</div></div>
<div class="row"><div>{img("stage_pause")}</div><div>
<h4>Bar-quantized pause</h4>
<p>The <b>❚❚</b> button stops the song at the start of a bar (it blinks while waiting). <b>▶ CONTINUE</b> goes on from the same bar. When the song is stopped, you can pick a bar on the waveform and tap <b>▶ FROM HERE</b>.</p>
<h4>Songs of the show</h4>
<p><b>STOP</b> stops everything, <b>NEXT</b> plays the next song of the playlist. Below are buttons for all songs: a tap starts the song from the beginning.</p>
<p class="small">The interface is in Russian; button positions match the screenshots.</p>
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">7</span>Settings: sound and outputs</h2>
<div class="row"><div>{img("set2")}</div><div>
<ul>
<li><b>Sound card</b>: Auto uses the USB interface when connected, otherwise the phone speaker.</li>
<li><b>Audio reliability</b> counts dropouts. <b>Card report</b> collects data about the interface and the phone into a file you can send to the author.</li>
<li><b>Output test</b> plays a short beep on the chosen output pair.</li>
<li><b>Card channel mode</b>: appears for interfaces with 4 or more outputs. <i>Indexed</i> suits most interfaces, <i>Quad</i> and <i>Quad DSP</i> are other channel layouts. If the sound of outputs 3-4 is also heard on 1-2 — <i>Direct USB</i>: the app feeds the interface itself, bypassing Android (this is how Traktor Audio 2 works: master 1-2, headphones 3-4).</li>
<li><b>Buffer</b> is the audio safety margin. Hear clicks — increase it.</li>
</ul>
</div></div>
<div class="row"><div>{img("set3")}</div><div>
<h4>Routing</h4>
<p>Every track, the <b>metronome</b> and <b>CUE</b> can go to their own output pair. For example: music to the room (1-2), click and cues to the headphones only (3-4). A mono output (1 or 2 alone) can be chosen too.</p>
<p>The <b>Card outputs</b> table shows what plays on each output. Red marks what has no output on the interface — such tracks play on 1-2.</p>
</div></div>
''', f))
        P.append(page(f'''
<h2><span class="sn">8</span>Metronome, Link and playback</h2>
<div class="row"><div>{img("set4")}</div><div>
<ul>
<li><b>Metronome ON</b> — the click plays through the whole song; OFF — only the count-in.</li>
<li><b>Count-in before the song</b>: none, 1, 2 or 4 bars. Tempo and signature come from the song.</li>
<li><b>Ableton Link</b> syncs tempo and bar with Ableton Live and other Link apps on the same Wi-Fi network.</li>
<li><b>Stop after the scene</b> — when all clips of the song have finished, everything stops, the click too.</li>
<li><b>Keep the screen on</b> while the app is open.</li>
</ul>
</div></div>
<h4>Before the show</h4>
<ol>
<li>Connect the interface, check the <b>output test</b> and the routing.</li>
<li>Build the playlist and run through every song on STAGE.</li>
<li>Turn on Do Not Disturb and airplane mode (if you don’t need Link) — notifications won’t interrupt the sound.</li>
<li>Set a safe buffer (80 ms) and check that “Audio reliability” shows no dropouts.</li>
</ol>
<p class="small">Playback Live {VERSION} · © 2026 Salavat (SALYCH MUSIC) · free software under the GNU GPL v3 · source code: {SOURCE}<br>
Ableton Link is a trademark of Ableton AG; Playback Live is not affiliated with Ableton.</p>
''', f))
    return P


def write(name, lc, title, pages):
    os.makedirs(OUT, exist_ok=True)
    html = os.path.join(OUT, name + ".html")
    pdf = os.path.join(OUT, name + ".pdf")
    open(html, "w", encoding="utf-8").write(
        f'<!doctype html><html lang="{lc}"><head><meta charset="utf-8"><title>{title}</title><style>{CSS}</style></head>'
        f'<body>{"".join(pages)}</body></html>')
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--no-pdf-header-footer", f"--print-to-pdf={pdf}",
                    "file://" + html], capture_output=True, check=True)
    print(pdf, os.path.getsize(pdf) // 1024, "KB,", len(pages), "pages")


if __name__ == "__main__":
    write("Playback_Live_Install_RU", "ru", "Установка Playback Live", install("ru"))
    write("Playback_Live_Install_EN", "en", "Installing Playback Live", install("en"))
    write("Playback_Live_Manual_RU", "ru", "Playback Live — руководство", manual("ru"))
    write("Playback_Live_Manual_EN", "en", "Playback Live — user guide", manual("en"))
