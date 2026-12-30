import { useSyncExternalStore } from 'react';
import type { Stats } from '../modules/pro-engine';

/** Readings of the camera arrive eight times a second. Only the small pieces that show them are redrawn. */
let stats: Stats = { kind: 'stats', iso: 0, ns: 0, focus: 0, sharp: 0, levels: [], sound: [], mic: '', heat: 0 };
let tilt = { roll: 0, flat: false, x: 0, y: 0 };
const one = new Set<() => void>(), two = new Set<() => void>();
const on = (set: Set<() => void>) => (f: () => void) => { set.add(f); return () => { set.delete(f); }; };
const onStats = on(one), onTilt = on(two);
export const pushStats = (s: Stats) => { stats = s; one.forEach(f => f()); };
export const pushTilt = (t: typeof tilt) => { tilt = t; two.forEach(f => f()); };
export const readStats = () => stats;
export const useStats = () => useSyncExternalStore(onStats, readStats);
/** Redraws only when the chosen part changes. */
export const useReading = <T extends string | number | boolean>(pick: (s: Stats) => T) => useSyncExternalStore(onStats, () => pick(stats));
export const useTilt = () => useSyncExternalStore(onTilt, () => tilt);
