import { useCallback, useEffect, useRef, useState } from 'react';
import { engine, Hand } from '../modules/pro-engine';
import { Lang, setLanguage, systemLang } from './i18n';
import { effects, filters, frames, Mode, modes, retros, SceneId, scenes } from './logic';

export type Flash = 'off' | 'auto' | 'on';
export type Layout = 'pip' | 'round' | 'rows' | 'sides';
export interface Settings {
    welcomed: boolean; language: Lang | 'auto';
    mode: Mode; front: boolean; pro: boolean;
    height: number; fps: number; codec: 'h264' | 'hevc'; mbps: number; slowFps: number; every: number; steady: boolean;
    shape: number; raw: boolean; keep: boolean; flash: Flash; timer: 0 | 3 | 10;
    flat: boolean; soft: boolean; mirror: boolean; halfShutter: boolean;
    hand: Hand; filter: string; melt: number; retro: string; effect: string; fxAmount: number; fxHue: number; frame: string; pose: string; scene: SceneId; seconds: number; gps: boolean;
    zebra: number; peak: boolean; heat: boolean; levels: boolean; meter: boolean; horizon: boolean; grid: boolean;
    micClean: boolean; micGain: number; micDevice: string; mute: boolean;
    layout: Layout; x: number; y: number; swapped: boolean;
    keys: boolean; bad: string[]; presets: Preset[];
}
const kept = ['mode', 'front', 'pro', 'height', 'fps', 'codec', 'mbps', 'slowFps', 'every', 'steady', 'shape', 'raw', 'flash', 'flat', 'soft', 'halfShutter', 'hand', 'filter', 'melt', 'retro', 'effect', 'fxAmount', 'fxHue', 'frame', 'scene', 'seconds', 'zebra', 'peak', 'heat', 'levels', 'meter', 'horizon', 'grid', 'micClean', 'micGain', 'layout', 'x', 'y', 'swapped'] as const;
/** A set of settings under one name: one touch brings it back. */
export interface Preset { id: string; name: string; /** shown over the camera */ star: boolean; own?: boolean; values: Partial<Pick<Settings, typeof kept[number]>> }

export const defaults: Settings = {
    welcomed: false, language: 'auto', mode: 'photo', front: false, pro: false,
    height: 1080, fps: 30, codec: 'h264', mbps: 0, slowFps: 120, every: 1, steady: true,
    shape: 4 / 3, raw: false, keep: false, flash: 'off', timer: 0, flat: false, soft: false, mirror: false, halfShutter: false,
    hand: {}, filter: 'none', melt: .5, retro: '', effect: 'none', fxAmount: .6, fxHue: 0, frame: 'none', pose: '', scene: 'auto', seconds: 4, gps: false, zebra: 0, peak: false, heat: false, levels: false, meter: false, horizon: false, grid: false,
    micClean: false, micGain: 1, micDevice: '', mute: false, layout: 'pip', x: 1, y: 0, swapped: false, keys: true, bad: [],
    presets: [
        { id: 'day', name: 'Обычная', star: true, own: true, values: { mode: 'photo', front: false, pro: false, hand: {}, filter: 'none', retro: '', effect: 'none', frame: 'none', scene: 'auto', flat: false, soft: false, halfShutter: false, zebra: 0, peak: false, heat: false, levels: false, meter: false } },
        { id: 'duo', name: 'Две камеры', star: true, own: true, values: { mode: 'duo', pro: false, hand: {}, filter: 'none' } },
        { id: 'film', name: 'Кино 24', star: true, own: true, values: { mode: 'video', front: false, pro: true, height: 2160, fps: 24, halfShutter: true, codec: 'hevc', levels: true, meter: true, filter: 'none', flat: false } },
        { id: 'grade', name: 'Под цветокоррекцию', star: false, own: true, values: { mode: 'video', front: false, pro: true, height: 2160, fps: 30, codec: 'hevc', flat: true, soft: true, levels: true, zebra: .95, meter: true, filter: 'none' } },
        { id: 'stars', name: 'Ночь со штатива', star: false, own: true, values: { mode: 'photo', front: false, pro: true, hand: { iso: 400, ns: 4e9, focus: 0 }, raw: true, flash: 'off', levels: true, filter: 'none' } },
    ],
};
export const snapshot = (s: Settings): Preset['values'] => Object.fromEntries(kept.map(k => [k, s[k]])) as Preset['values'];

const bounds: Partial<Record<keyof Settings, [number, number]>> = { height: [480, 4320], fps: [1, 240], mbps: [0, 400], slowFps: [60, 960], every: [.1, 600], shape: [1, 1.78], melt: [0, 1], fxAmount: [0, 1], fxHue: [0, 1], seconds: [1, 60], zebra: [0, 1], micGain: [0, 8], x: [0, 1], y: [0, 1] };
const choices: Partial<Record<keyof Settings, readonly unknown[]>> = { language: ['auto', 'ru', 'de', 'en', 'uk'], mode: modes.map(m => m.id), filter: filters.map(f => f.id), retro: ['', ...retros.map(r => r.id)], effect: effects.map(e => e.id), scene: scenes.map(x => x.id), frame: frames.map(f => f.id), codec: ['h264', 'hevc'], flash: ['off', 'auto', 'on'], timer: [0, 3, 10], layout: ['pip', 'round', 'rows', 'sides'] };
/** Accepts anything found on the disk: an unknown or broken value simply becomes the default. */
export function parse(text: string): Settings {
    let raw: Record<string, unknown> = {};
    try { const v = JSON.parse(text); if (v && typeof v === 'object' && !Array.isArray(v)) raw = v; } catch { /* first start */ }
    const out = { ...defaults } as unknown as Record<string, unknown>;
    for (const key of Object.keys(defaults) as (keyof Settings)[]) {
        const v = raw[key], d = defaults[key];
        if (v === undefined || typeof v !== typeof d && key !== 'language' || Array.isArray(v) !== Array.isArray(d) || v === null) continue;
        if (typeof v === 'number' && (!Number.isFinite(v) || bounds[key] && (v < bounds[key]![0] || v > bounds[key]![1]))) continue;
        if (choices[key] && !choices[key]!.includes(v)) continue;
        out[key] = v;
    }
    const s = out as unknown as Settings;
    s.hand = Object.fromEntries(Object.entries(s.hand).filter(([, v]) => typeof v === 'boolean' || typeof v === 'number' && Number.isFinite(v)));
    s.bad = s.bad.filter(b => typeof b === 'string');
    s.presets = s.presets.filter(p => p && typeof p.id === 'string' && typeof p.name === 'string' && p.values && typeof p.values === 'object');
    if (!s.presets.length) s.presets = defaults.presets;
    return s;
}
export function useSettings() {
    const [settings, set] = useState(defaults), [loaded, setLoaded] = useState(false), latest = useRef(settings);
    useEffect(() => { engine.load('settings').catch(() => '').then(text => { latest.current = parse(text); set(latest.current); setLoaded(true); }); }, []);
    useEffect(() => { setLanguage(settings.language === 'auto' ? systemLang() : settings.language); }, [settings.language]);
    useEffect(() => { if (!loaded) return; const t = setTimeout(() => { engine.save('settings', JSON.stringify(settings)).catch(e => console.warn('settings', e)); }, 400); return () => clearTimeout(t); }, [settings, loaded]);
    const update = useCallback((patch: Partial<Settings>) => { latest.current = { ...latest.current, ...patch }; set(latest.current); }, []);
    return { settings, loaded, update, latest };
}
