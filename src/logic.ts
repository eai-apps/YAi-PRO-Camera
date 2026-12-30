import type { LensFacts, PhoneFacts, VideoChoice } from '../modules/pro-engine';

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
export function zoomSteps(p: PhoneFacts, front: boolean, bad: string[] = []): Step[] {
    const main = mainLens(p, front), steps: Step[] = [{ zoom: 1, lens: main.key }];
    const near = (z: number) => steps.some(s => Math.abs(Math.log(s.zoom / z)) < .18);
    if (main.minZoom < .95) steps.push({ zoom: main.minZoom, lens: main.key });
    for (const l of p.lenses) if (l.front === front && l !== main && !bad.includes(l.key) && l.ratio > 0 && !near(l.ratio)) steps.push({ zoom: l.ratio, lens: main.virtual ? main.key : l.key });
    for (const z of [2, 5]) if (main.maxZoom >= z && !near(z)) steps.push({ zoom: z, lens: main.key });
    return steps.sort((a, b) => a.zoom - b.zoom);
}
export const zoomRange = (l: LensFacts): [number, number] => [l.minZoom * l.ratio, Math.min(l.maxZoom, 30) * l.ratio];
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

/** gain rgb, lift rgb, gamma, saturation, contrast, vignette, grain */
export interface Filter { id: string; name: string; grade: number[]; retro?: boolean }
export const filters: Filter[] = [
    { id: 'none', name: 'Без фильтра', grade: [1, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0] },
    { id: 'warm', name: 'Тёплый', grade: [1.06, 1, .9, .01, 0, 0, 1.02, 1.05, 1.03, 0, 0] },
    { id: 'cold', name: 'Холодный', grade: [.93, 1, 1.07, 0, .005, .015, 1, .98, 1.04, 0, 0] },
    { id: 'rich', name: 'Сочный', grade: [1.01, 1, 1, 0, 0, 0, 1.02, 1.28, 1.08, 0, 0] },
    { id: 'matte', name: 'Матовый', grade: [.97, .97, .98, .06, .06, .065, 1.03, .84, .93, 0, 0] },
    { id: 'cinema', name: 'Кинотеатр', grade: [1.05, .99, .93, 0, .022, .038, .98, .94, 1.1, .16, 0] },
    { id: 'mono', name: 'Чёрно-белый', grade: [1, 1, 1, 0, 0, 0, 1.02, 0, 1.08, 0, 0] },
    { id: 'noir', name: 'Нуар', grade: [1, 1, 1, 0, 0, 0, .92, 0, 1.36, .4, .05] },
    { id: 'retro', name: 'Ретро', grade: [1.08, .98, .8, .065, .04, .03, 1.02, .8, .95, .42, .11], retro: true },
];
