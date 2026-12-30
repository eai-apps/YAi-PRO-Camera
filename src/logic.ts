import type { LensFacts, PhoneFacts, Skill, Trace, VideoChoice } from '../modules/pro-engine';

/** Rules without a screen: what to ask from this phone so that it surely agrees. */
export type Mode = 'slow' | 'lapse' | 'video' | 'photo' | 'portrait' | 'cinema' | 'duo';
export const modes: { id: Mode; name: string }[] = [{ id: 'slow', name: 'Замедленно' }, { id: 'lapse', name: 'Ускоренно' }, { id: 'cinema', name: 'Кино' }, { id: 'video', name: 'Видео' }, { id: 'photo', name: 'Фото' }, { id: 'portrait', name: 'Портрет' }, { id: 'duo', name: 'Две камеры' }];
export const isPhoto = (m: Mode) => m === 'photo' || m === 'portrait';

export const mainLens = (p: PhoneFacts, front: boolean) => p.lenses.find(l => l.front === front && !l.hidden && !l.inner) ?? p.lenses.find(l => l.front === front) ?? p.lenses[0];
/** By hand only single lenses obey, so in PRO a group of lenses steps aside. */
export const phoneFor = (p: PhoneFacts, pro: boolean): PhoneFacts => pro && p.lenses.some(l => l.virtual) ? { ...p, lenses: p.lenses.filter(l => !l.virtual) } : p;
/** A mode the phone cannot do is not shown at all. */
export function modesOf(p: PhoneFacts): Mode[] {
    return modes.map(m => m.id).filter(m => m === 'slow' ? p.lenses.some(l => l.slow.length) : m === 'duo' ? !!pairOf(p) : true);
}
/** Back and front camera that may work together. Phones before Android 11 do not tell, so there it is worth trying. */
export function pairOf(p: PhoneFacts): [string, string] | null {
    const back = p.lenses.find(l => !l.front && !l.hidden && !l.virtual && Math.abs(l.ratio - 1) < .1), front = p.lenses.find(l => l.front && !l.hidden && !l.virtual);
    if (!back || !front) return null;
    if (!p.pairsKnown) return [back.key, front.key];
    for (const set of p.pairs) { const b = set.includes(back.key) ? back : p.lenses.find(l => !l.front && set.includes(l.key)), f = p.lenses.find(l => l.front && set.includes(l.key)); if (b && f) return [b.key, f.key]; }
    return null;
}
/** The nearest thing the lens really films: first the size, then the rate, then the codec. */
export function videoFor(l: LensFacts, height: number, fps: number, codec: 'h264' | 'hevc'): { w: number; h: number; fps: number; codec: 'h264' | 'hevc' } {
    if (!l.videos.length) return { w: 1280, h: 720, fps: 30, codec: 'h264' };
    const far = (v: VideoChoice) => (v.h === height ? 0 : v.h < height ? (height - v.h) / 100 : 100 + v.h) * 100 + Math.abs(v.fps - fps);
    const v = [...l.videos].sort((a, b) => far(a) - far(b))[0];
    return { w: v.w, h: v.h, fps: v.fps, codec: v.codecs.includes(codec) ? codec : v.codecs[0] };
}
export function slowFor(l: LensFacts, fps: number) { return [...l.slow].sort((a, b) => Math.abs(a.fps - fps) - Math.abs(b.fps - fps) || b.h - a.h)[0]; }

export interface Step { zoom: number; lens: string }
/** Buttons of enlargement: real lenses first, then the steps in between. Zoom is counted from the main camera. */
export const ULTRA = 50;
export const canUltra = (p: PhoneFacts) => !!p.skills?.includes('over');
/** The strongest real glass of this side: everything beyond it is digital. */
export const optical = (p: PhoneFacts, front: boolean) => p.lenses.filter(l => l.front === front).reduce((a, b) => b.ratio > a.ratio ? b : a, mainLens(p, front));
export function zoomSteps(p: PhoneFacts, front: boolean, bad: string[] = []): Step[] {
    const main = mainLens(p, front), steps: Step[] = [{ zoom: 1, lens: main.key }];
    const near = (z: number) => steps.some(s => Math.abs(Math.log(s.zoom / z)) < .18);
    if (main.minZoom < .95) steps.push({ zoom: main.minZoom, lens: main.key });
    for (const l of p.lenses) if (l.front === front && l !== main && !bad.includes(l.key) && l.ratio > 0 && !near(l.ratio)) steps.push({ zoom: l.ratio, lens: main.virtual ? main.key : l.key });
    for (const z of [2, 5]) if (main.maxZoom >= z && !near(z)) steps.push({ zoom: z, lens: main.key });
    if (canUltra(p) && !front) { const far = p.lenses.filter(l => l.front === front && !bad.includes(l.key)).reduce((a, b) => b.ratio > a.ratio ? b : a, main); steps.push({ zoom: ULTRA, lens: main.virtual ? main.key : far.key }); }
    return steps.sort((a, b) => a.zoom - b.zoom);
}
export const zoomRange = (l: LensFacts, ultra = false): [number, number] => [l.minZoom * l.ratio, ultra && !l.front ? ULTRA : Math.min(l.maxZoom, 30) * l.ratio];
export const zoomName = (z: number) => { const r = Math.round(z * 10) / 10; return r < 1 ? r.toFixed(1).replace(/^0/, '') .replace('.', ',') : Number.isInteger(r) || r >= 10 ? String(Math.round(r)) : r.toFixed(1).replace('.', ','); };

const shutters = [1 / 24000, 1 / 16000, 1 / 12000, 1 / 8000, 1 / 6400, 1 / 5000, 1 / 4000, 1 / 3200, 1 / 2500, 1 / 2000, 1 / 1600, 1 / 1250, 1 / 1000, 1 / 800, 1 / 640, 1 / 500, 1 / 400, 1 / 320, 1 / 250, 1 / 240, 1 / 200, 1 / 160, 1 / 125, 1 / 120, 1 / 100, 1 / 96, 1 / 80, 1 / 60, 1 / 50, 1 / 48, 1 / 40, 1 / 30, 1 / 25, 1 / 24, 1 / 20, 1 / 15, 1 / 13, 1 / 10, 1 / 8, 1 / 6, 1 / 5, 1 / 4, .3, .4, .5, .6, .8, 1, 1.3, 1.6, 2, 2.5, 3, 4, 5, 6, 8, 10, 13, 15, 20, 25, 30];
const isos = [12, 16, 20, 25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 25600];
const between = (list: number[], from: number, to: number) => { const own = list.filter(v => v >= from * .999 && v <= to * 1.001); return own.length ? own : [from, to]; };
/** A film cannot expose a frame longer than the frame lasts. */
export const shutterList = (l: LensFacts, fps: number, film: boolean) => between(shutters, l.minNs / 1e9, film ? Math.min(l.maxNs / 1e9, 1 / fps) : l.maxNs / 1e9).map(s => s * 1e9);
export const isoList = (l: LensFacts) => between(isos, l.minIso, l.maxIso);
export const kelvinList = Array.from({ length: 81 }, (_, i) => 2000 + i * 100);
/** Thirds of a stop. */
export const evList = (l: LensFacts) => { const out: number[] = []; for (let i = Math.ceil(l.minEv * 3 - .01) + 0; i <= l.maxEv * 3 + .01; i++) out.push(i / 3 + 0); return out.length ? out : [0]; };
/** Even steps in dioptres, from infinity to the nearest point. */
export const focusList = (l: LensFacts) => Array.from({ length: 61 }, (_, i) => l.near * i / 60);
export const nearest = (list: number[], v: number) => list.reduce((best, x, i) => Math.abs(x - v) < Math.abs(list[best] - v) ? i : best, 0);
/** The rule of 180 degrees: half of a frame is light, half is dark. */
export const filmShutter = (fps: number) => 1e9 / (fps * 2);

export const shutterName = (ns: number) => { const s = ns / 1e9; return s >= .29 ? `${Math.round(s * 10) / 10}″`.replace('.', ',') : s <= 0 ? '—' : `1/${Math.round(1 / s)}`; };
export const evName = (v: number) => (Math.abs(v) < .05 ? '0' : `${v > 0 ? '+' : '−'}${Math.abs(v).toFixed(1).replace('.', ',')}`);
export const focusName = (d: number) => (d < .05 ? '∞' : d >= 1 ? `${Math.round(100 / d)} см` : `${(1 / d).toFixed(1).replace('.', ',')} м`);
export const clock = (ms: number) => { const s = Math.floor(ms / 1000), h = Math.floor(s / 3600), two = (n: number) => String(n).padStart(2, '0'); return `${h ? `${h}:` : ''}${two(Math.floor(s / 60) % 60)}:${two(s % 60)}`; };
/** Bits the engine writes by itself; the same rule stands in Tape.kt and Tape.swift. */
export const autoMbps = (w: number, h: number, fps: number, hevc: boolean) => 20 * (w * h / (1920 * 1080)) ** .8 * Math.max(1, fps / 30) ** .6 * (hevc ? .7 : 1);
export const minutesLeft = (bytes: number, mbps: number) => Math.max(0, Math.floor((bytes - 400e6) * 8 / ((mbps + .3) * 1e6) / 60));

/** grade: gain rgb, lift rgb, gamma, saturation, contrast, vignette, grain. film: see Look in the engine's contract. */
export interface Filter { id: string; name: string; grade: number[]; film?: number[] }
const plain = [1, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0];
const tint = (shade: number[], shine: number[], k: number, curve = 0) => [...shade, ...shine, k, curve, 0, 0, 0, 0, 0, 0, 0, 0];
export const filters: Filter[] = [
    { id: 'none', name: 'Без фильтра', grade: plain },
    { id: 'warm', name: 'Тёплый', grade: [1.06, 1, .9, .01, 0, 0, 1.02, 1.05, 1.03, 0, 0] },
    { id: 'cold', name: 'Холодный', grade: [.93, 1, 1.07, 0, .005, .015, 1, .98, 1.04, 0, 0] },
    { id: 'rich', name: 'Сочный', grade: [1.01, 1, 1, 0, 0, 0, 1.02, 1.28, 1.08, 0, 0] },
    { id: 'matte', name: 'Матовый', grade: [.97, .97, .98, .06, .06, .065, 1.03, .84, .93, 0, 0] },
    { id: 'cinema', name: 'Кинотеатр', grade: [1.02, .99, .97, 0, .008, .014, 1, .98, 1.04, .14, 0], film: tint([.8, 1.03, 1.12], [1.09, 1, .86], .8, .3) },
    { id: 'gold', name: 'Золотой час', grade: [1.06, 1, .9, .012, .004, 0, 1.05, 1.08, 1, .08, 0], film: [1.02, .96, 1.02, 1.1, 1, .8, .8, .1, .25, .15, 0, 0, 0, 0, 0, 0] },
    { id: 'air', name: 'Воздух', grade: [1.02, 1.03, 1.05, .03, .035, .045, 1.14, .92, .94, 0, 0] },
    { id: 'night', name: 'Ночной город', grade: [1, .98, 1.04, 0, 0, .01, .98, 1.1, 1.08, .18, 0], film: [.72, .94, 1.2, 1.12, .96, .84, .9, .25, .3, 0, 0, 0, 0, 0, 0, 0] },
    { id: 'mono', name: 'Чёрно-белый', grade: [1, 1, 1, 0, 0, 0, 1.02, 0, 1.08, 0, 0] },
    { id: 'soft', name: 'Мягкий ч/б', grade: [1, 1, 1, .05, .05, .05, 1.08, 0, .94, 0, 0] },
    { id: 'noir', name: 'Нуар', grade: [1, 1, 1, 0, 0, 0, .92, 0, 1.36, .4, .05] },
    { id: 'sepia', name: 'Сепия', grade: [1, 1, 1, .02, .02, .02, 1.04, 0, 1.02, .14, 0], film: tint([.98, .78, .56], [1.08, 1, .84], 1, .1) },
    { id: 'silver', name: 'Серебро', grade: [1, 1, 1, .01, .01, .012, 1, .22, 1.16, .1, .03], film: tint([.92, .99, 1.08], [1, 1, 1], .8, .3) },
];
/** Five retro cameras; [ui/bodies.ts] holds how they look. */
export interface Retro extends Filter { film: number[]; words: string }
export const retros: Retro[] = [
    { id: 'moment', name: 'Момент', words: 'Мгновенный снимок на белой карточке', grade: [1.04, 1, .93, .07, .075, .08, 1.06, .86, .94, .22, .055], film: [.9, 1.02, 1.08, 1.05, 1, .88, .8, .15, .35, 0, .003, 0, 0, .7, 1, 0] },
    { id: 'party', name: 'Мыльница 98', words: 'Яркий цвет и дата в углу', grade: [1.03, 1.02, .94, .012, .012, .02, 1.04, 1.16, 1.08, .38, .065], film: [.95, 1.05, .98, 1.05, 1, .88, .7, .35, .3, .25, .004, 0, 0, .45, 0, 1] },
    { id: 'gold', name: 'Золотая 35', words: 'Тёплая плёнка, красные ореолы у ламп', grade: [1.07, 1, .86, .03, .02, .012, 1.05, 1.12, 1.02, .16, .07], film: [.88, 1.02, 1.03, 1.08, 1, .8, .85, .4, .2, .75, .0015, 0, 0, .15, 0, 0] },
    { id: 'mono', name: 'Моно 6×6', words: 'Глубокий чёрно-белый кадр', grade: [1, 1, 1, .015, .015, .015, .98, 0, 1.1, .24, .085], film: [.98, .99, 1.03, 1.03, 1, .95, .8, .55, .3, 0, 0, 0, 0, .1, 0, 0] },
    { id: 'eight', name: 'Восьмёрка', words: 'Домашнее кино: засветы, пылинки, царапины', grade: [1.12, .98, .76, .05, .03, .02, 1, .92, 1.02, .6, .12], film: [1.05, .96, .9, 1.06, 1, .8, .8, .25, .4, .3, .004, .55, .8, 1, 0, 0] },
];
export interface Effect { id: string; name: string; kind: number; /** the colour of this effect can be chosen */ hue?: boolean; /** nothing to regulate */ fixed?: boolean }
export const effects: Effect[] = [
    { id: 'none', name: 'Без эффекта', kind: 0, fixed: true }, { id: 'toy', name: 'Игрушечный мир', kind: 3 }, { id: 'pop', name: 'Один цвет', kind: 4, hue: true }, { id: 'duo', name: 'Два тона', kind: 5, hue: true },
    { id: 'star', name: 'Звёзды на огнях', kind: 9 }, { id: 'prism', name: 'Призма', kind: 8 }, { id: 'neon', name: 'Неон', kind: 7 }, { id: 'pencil', name: 'Карандаш', kind: 6 }, { id: 'comic', name: 'Комикс', kind: 10 },
    { id: 'mirror', name: 'Зеркало', kind: 1, fixed: true }, { id: 'kaleido', name: 'Калейдоскоп', kind: 2, fixed: true }, { id: 'pixel', name: 'Пиксели', kind: 11 },
];
export interface Frame { id: string; name: string; frame: number[] }
const even = (m: number, r: number, g: number, b: number, shape = 0) => [m, m, m, m, r, g, b, shape];
export const frames: Frame[] = [
    { id: 'none', name: 'Без рамки', frame: [] }, { id: 'line', name: 'Белая', frame: even(.035, 1, 1, 1) }, { id: 'mat', name: 'Паспарту', frame: even(.11, .97, .96, .93) }, { id: 'card', name: 'Карточка', frame: [.06, .24, .06, .06, .97, .96, .93, 0] }, { id: 'black', name: 'Чёрная', frame: even(.04, .03, .03, .035) },
    { id: 'gallery', name: 'Галерея', frame: even(.12, .07, .07, .08) }, { id: 'bars', name: 'Кинополосы', frame: even(0, 0, 0, 0.0001, 2.39) }, { id: 'square', name: 'Квадрат', frame: even(.05, 1, 1, 1, 1) }, { id: 'sand', name: 'Песок', frame: even(.07, .87, .78, .65) }, { id: 'rose', name: 'Роза', frame: even(.07, .9, .73, .72) }, { id: 'sea', name: 'Море', frame: even(.07, .25, .44, .52) },
];
/** What the engine paints with: a retro camera brings its own film, an effect lies under any of them. */
export function paintOf(s: { filter: string; retro: string; effect: string; fxAmount: number; fxHue: number; frame: string }): { grade: number[]; film?: number[]; fx?: number[]; frame?: number[] } {
    const f: Filter = retros.find(r => r.id === s.retro) ?? filters.find(x => x.id === s.filter) ?? filters[0], e = effects.find(x => x.id === s.effect), edge = frames.find(x => x.id === s.frame)?.frame;
    return { grade: f.grade, ...f.film ? { film: f.film } : {}, ...e?.kind ? { fx: [e.kind, s.fxAmount, s.fxHue] } : {}, ...edge?.length ? { frame: edge } : {} };
}

export type SceneId = 'auto' | 'night' | 'land' | 'object' | 'macro' | 'pano' | 'together' | 'water' | 'lights' | 'crowd';
export interface Scene { id: SceneId; name: string; icon: string; words: string; needs?: Skill; series?: number; lift?: number; ev?: number; trace?: Trace; melt?: boolean; close?: boolean; grid?: boolean }
export const scenes: Scene[] = [
    { id: 'auto', name: 'Авто', icon: 'sparkles-outline', words: '' },
    { id: 'night', name: 'Ночь', icon: 'moon-outline', words: 'Держи телефон ровно: снимаю 8 кадров и складываю в один', needs: 'series', series: 8, lift: 1.1 },
    { id: 'land', name: 'Пейзаж', icon: 'image-outline', words: 'Небо не выгорает, тени светлее: 4 кадра в одном', needs: 'series', series: 4, lift: .9, ev: -2 / 3, grid: true },
    { id: 'object', name: 'Предмет', icon: 'cube-outline', words: 'Коснись предмета: он останется резким, фон размоется', melt: true, grid: true },
    { id: 'macro', name: 'Макро', icon: 'flower-outline', words: 'Подойди ближе и коснись. Не резко — отодвинь телефон немного', close: true },
    { id: 'pano', name: 'Панорама', icon: 'scan-outline', words: 'Нажми и плавно веди телефон вбок. Ещё раз нажми — готово', needs: 'pano', trace: 'pano' },
    { id: 'together', name: 'Все вместе', icon: 'people-outline', words: 'Сними друзей, отдай телефон и встань рядом: из двух снимков выйдет один', needs: 'together', trace: 'together' },
    { id: 'water', name: 'Вода', icon: 'water-outline', words: 'Нужен штатив или опора: вода станет шёлковой', needs: 'trace', trace: 'water' },
    { id: 'lights', name: 'Огни', icon: 'car-outline', words: 'Нужен штатив: фары и фонарик рисуют линии', needs: 'trace', trace: 'lights' },
    { id: 'crowd', name: 'Без прохожих', icon: 'walk-outline', words: 'Нужен штатив: кто идёт мимо, исчезнет со снимка', needs: 'trace', trace: 'crowd' },
];
export const scenesOf = (p: PhoneFacts) => scenes.filter(s => !s.needs || p.skills?.includes(s.needs));

/** Apertures a person knows. The engine wants how far the lens is opened: f/1.4 is 1. */
export const apertures = [1.4, 1.8, 2, 2.8, 4, 5.6, 8, 11, 16];
export const openOf = (f: number) => 1.4 / f;
export const apertureName = (f: number) => `f/${String(f).replace('.', ',')}`;

/** Music and splices of a joined film. */
export const tunes = [{ id: '', name: 'Без музыки' }, { id: 'road', name: 'Дорога' }, { id: 'summer', name: 'Лето' }, { id: 'lofi', name: 'Лоу-фай' }, { id: 'cinema', name: 'Большое кино' }, { id: 'party', name: 'Вечеринка' }, { id: 'neon', name: 'Неон' }, { id: 'sea', name: 'Море' }, { id: 'dream', name: 'Сон' }];
export const cuts = [{ id: '', name: 'Встык' }, { id: 'black', name: 'Через чёрное' }, { id: 'zoom', name: 'Наезд' }, { id: 'white', name: 'Вспышка' }, { id: 'whip', name: 'Рывок' }, { id: 'spin', name: 'Поворот' }, { id: 'glitch', name: 'Сбой' }];
/** iPhone passes films into each other in fewer ways so far. */
export const cutsOf = (skills: Skill[] = []) => skills.includes('cuts') ? cuts : cuts.slice(0, 3);
