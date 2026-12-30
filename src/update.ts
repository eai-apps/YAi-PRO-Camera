import { useSyncExternalStore } from 'react';
import { AppState, Platform } from 'react-native';
import { engine } from '../modules/pro-engine';
import release from './release.json';

export interface Info { code: number; version: string; notes: string[]; apk: string; sha256: string }
export interface State { step: 'idle' | 'checking' | 'loading' | 'ready' | 'latest' | 'error'; info?: Info; part: number; error: string; later: boolean; news: boolean }

/** Set by the build on GitHub; no address is written into the code. */
const from = process.env.EXPO_PUBLIC_UPDATE_URL ?? '';
export const canUpdate = Platform.OS === 'android' && !!from;

export function newer(info: unknown, code: number): info is Info {
    const i = info as Partial<Info> | null;
    return !!i && typeof i.code === 'number' && i.code > code && typeof i.version === 'string' && Array.isArray(i.notes)
        && /^[\w.-]+\.apk$/.test(i.apk ?? '') && /^[0-9a-f]{64}$/.test(i.sha256 ?? '');
}

let state: State = { step: 'idle', part: 0, error: '', later: false, news: false };
const listeners = new Set<() => void>();
const set = (next: Partial<State>) => { state = { ...state, ...next }; listeners.forEach(f => f()); };
export const useUpdate = () => useSyncExternalStore(f => { listeners.add(f); return () => { listeners.delete(f); }; }, () => state, () => state);
export const later = () => set({ later: true });
export const newsSeen = () => set({ news: false });

let looked = 0;
/** Looks for a new version and downloads it at once. `asked`: the owner pressed the button, so say what went wrong. */
export async function check(asked = false) {
    if (!canUpdate || state.step === 'checking' || state.step === 'loading') return;
    if (asked) set({ later: false });
    else if (state.step === 'ready' || Date.now() - looked < 3600_000) return;
    looked = Date.now(); set({ step: 'checking', error: '' });
    try {
        const reply = await fetch(`${from}/update.json?t=${looked}`);
        if (!reply.ok) throw new Error(`HTTP ${reply.status}`);
        const info: unknown = await reply.json();
        if (!newer(info, engine.versionCode())) { set({ step: 'latest' }); return; }
        set({ step: 'loading', info, part: 0 });
        await engine.updateGet(`${from}/${info.apk}`, info.sha256);
        set({ step: 'ready' });
    } catch (e) {
        looked = 0; set(asked ? { step: 'error', error: String((e as Error)?.message ?? e).replace(/^.*?: (?=[А-ЯЁ])/s, '') } : { step: 'idle' });
    }
}
export const install = () => { void engine.updateInstall(); };

/** At start: what changed since the last launch, then a look for something newer. */
export function startUpdates() {
    if (Platform.OS !== 'android') return () => undefined;
    void engine.load('seen').then(async seen => {
        if (seen === JSON.stringify(release.version)) return;
        if (seen) set({ news: true });
        await engine.save('seen', JSON.stringify(release.version));
    }).catch(() => undefined);
    const heard = engine.addListener('onUpdate', e => e.error ? set({ step: 'error', error: e.error, later: false }) : set({ part: e.progress ?? 0 }));
    const back = AppState.addEventListener('change', s => { if (s === 'active') void check(); });
    void check();
    return () => { heard.remove(); back.remove(); };
}
