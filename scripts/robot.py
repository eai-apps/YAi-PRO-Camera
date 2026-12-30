#!/usr/bin/env python3
"""Walks through the installed app like a person and keeps a picture of every screen. usage: robot.py <android api>"""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path
OUT = Path('smoke-output'); OUT.mkdir(exist_ok=True); APP = 'com.yai.procamera'; API = int(sys.argv[1])
def adb(*a, t=60): return subprocess.check_output(['adb', *a], timeout=t)
def window():
    for _ in range(6):
        try:
            r = adb('shell', 'am', 'instrument', '-w', '-e', 'class', 'expo.modules.proengine.SnapshotTest', 'expo.modules.proengine.test/androidx.test.runner.AndroidJUnitRunner').decode()
            return ET.fromstring(re.search(r'INSTRUMENTATION_STATUS: xml=(.*?)(?:\r?\nINSTRUMENTATION_|\Z)', r, re.S).group(1).strip())
        except (AttributeError, ET.ParseError, subprocess.SubprocessError): time.sleep(1)
    raise AssertionError('no window')
def says(n): return (n.get('content-desc') or n.get('text') or '').strip()
def find(label, root=None, begins=False):
    for n in (root if root is not None else window()).iter('node'):
        s = says(n)
        if (s.casefold() == label.casefold() or begins and s.casefold().startswith(label.casefold())) and n.get('enabled') == 'true':
            b = list(map(int, re.findall(r'-?\d+', n.get('bounds', ''))))
            if len(b) == 4 and b[2] > b[0] and b[3] > b[1]: return (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
def wait(label, t=40, begins=False):
    end = time.monotonic() + t
    while time.monotonic() < end:
        p = find(label, begins=begins)
        if p: return p
        time.sleep(1)
    shot('lost'); print('on screen:', [says(n) for n in window().iter('node') if says(n)][:90]); raise AssertionError(f'not found: {label}')
def tap(label, begins=False, t=40): x, y = wait(label, t, begins); adb('shell', 'input', 'tap', str(x), str(y)); time.sleep(1.2)
def shot(name): print('picture', name, flush=True); (OUT / f'{name}.png').write_bytes(adb('exec-out', 'screencap', '-p')); assert adb('shell', 'pidof', APP).strip()
def scroll():
    w, h = map(int, adb('shell', 'wm', 'size').decode().split()[-1].split('x')); adb('shell', 'input', 'swipe', str(w // 2), str(h * 3 // 4), str(w // 2), str(h // 3), '500'); time.sleep(1)
def hunt(label):
    for _ in range(14):
        if find(label): return tap(label)
        scroll()
    raise AssertionError(f'not found after scrolling: {label}')
def files(): return adb('shell', 'ls', '/sdcard/DCIM/YAi\\ Pro\\ Camera/', '2>/dev/null', '||', 'true').decode().split()

wait('Видоискатель', 90); shot('01-photo')
if API >= 30:
    tap('Снять фото'); time.sleep(4); assert any(f.endswith('.jpg') for f in files()), files(); shot('02-taken')
def reach(label, beside):
    """A button may stand beyond the edge of its row: the row is pulled until it comes."""
    y = wait(beside)[1]; w = int(adb('shell', 'wm', 'size').decode().split()[-1].split('x')[0])
    for _ in range(9):
        if find(label): return tap(label)
        y = (find(beside) or (0, y))[1]
        # A quick pull is taken for a touch by the slow phone of the emulator.
        adb('shell', 'input', 'swipe', str(w * 4 // 5), str(y), str(w // 4), str(y), '1200'); time.sleep(1)
    shot('lost'); raise AssertionError(f'not in the row: {label}')
def taken(before, seconds, what):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if len(files()) > before: return
        time.sleep(1)
    shot('lost'); raise AssertionError(f'no photo: {what}')
tap('Фильтры'); shot('03-filters'); tap('Ретро-камеры'); tap('Мыльница 98'); time.sleep(1); shot('16-retro'); tap('Момент'); time.sleep(1); shot('17-instant'); tap('Момент')
tap('Эффекты'); tap('Игрушечный мир'); time.sleep(1); shot('18-effect')
reach('Карандаш', 'Игрушечный мир'); time.sleep(1); shot('25-pencil'); tap('Рамки'); tap('Паспарту'); time.sleep(1); shot('26-frame'); tap('Без рамки'); tap('Эффекты')
for _ in range(4):
    if find('Без эффекта'): break
    _, y = wait('Карандаш'); adb('shell', 'input', 'swipe', '200', str(y), '900', str(y), '1000'); time.sleep(.8)
tap('Без эффекта'); tap('Фильтры')
tap('Позы'); tap('Рука на поясе'); time.sleep(1); shot('27-pose'); tap('Без подсказки'); tap('Позы')
tap('Сцены'); time.sleep(1); shot('19-scenes'); reach('Предмет', 'Авто'); time.sleep(6); shot('20-object')
if API >= 30: before = len(files()); tap('Ночь'); time.sleep(2); tap('Снять фото'); taken(before, 60, 'night'); shot('21-night')
reach('Вода', 'Предмет'); wait('Видоискатель', 40); time.sleep(2); tap('2 с'); before = len(files()); tap('Снять фото'); taken(before, 40, 'water'); shot('22-water')
_, y = wait('Вода')
for _ in range(5):
    if find('Авто'): break
    adb('shell', 'input', 'swipe', '200', str(y), '900', str(y), '1000'); time.sleep(.8)
tap('Авто'); wait('Видоискатель', 40); tap('Сцены')
if find('Увеличение 50'): tap('Увеличение 50'); time.sleep(2); shot('23-ultra'); tap('Увеличение 1')
tap('Видео'); wait('Видоискатель', 40); shot('04-video')
tap('Начать запись'); wait('Стоп', 30); time.sleep(3); shot('05-recording'); tap('Пауза'); wait('Продолжить'); shot('06-paused'); tap('Продолжить'); time.sleep(2); tap('Стоп'); wait('Начать запись', 40)
assert any(f.endswith('.mp4') for f in files()), files()
tap('Ручные настройки'); time.sleep(1); tap('Гистограмма'); tap('Зебра'); tap('Резкость'); time.sleep(1); shot('07-pro')
if find('Яркость, 0'): tap('Яркость, 0'); shot('08-dial')
if find('ISO', begins=True): tap('ISO', begins=True); shot('09-iso')
tap('Ручные настройки'); tap('Наборы настроек'); shot('10-presets'); tap('Обычная'); wait('Снять фото')
for mode, name in (('Портрет', '11-portrait'), ('Кино', '24-cinema')): tap(mode); wait('Видоискатель', 40); time.sleep(8); shot(name)
tap('Настройки'); shot('12-settings'); hunt('Что умеет этот телефон'); time.sleep(1); shot('13-phone'); adb('shell', 'input', 'keyevent', 'BACK'); time.sleep(1); adb('shell', 'input', 'keyevent', 'BACK'); time.sleep(1)
wait('Видоискатель', 40); tap('Снятое'); time.sleep(3); shot('14-shots'); adb('shell', 'input', 'keyevent', 'BACK'); wait('Видоискатель', 40)
adb('shell', 'input', 'keyevent', 'HOME'); time.sleep(3); adb('shell', 'am', 'start', '-n', f'{APP}/.MainActivity'); wait('Видоискатель', 60); shot('15-back')
print('robot is happy')
