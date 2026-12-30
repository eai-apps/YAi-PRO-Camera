import { requireNativeModule, requireNativeView } from 'expo';
import type { ComponentType } from 'react';
import type { ViewProps } from 'react-native';

/** The one contract of the camera engine: Kotlin and Swift answer to the same names, numbers and units. */
export interface VideoChoice { w: number; h: number; fps: number; codecs: ('h264' | 'hevc')[] }
export interface LensFacts {
    key: string; front: boolean;
    /** the maker did not announce this lens: it may refuse to open */
    hidden: boolean;
    /** a glass inside a camera of several lenses */
    inner: boolean;
    /** several glasses that the system switches by itself; exact values are refused, so PRO uses the single ones */
    virtual?: boolean;
    /** angle compared with the main camera of the same side: 0.5 is wide, 2 is tele */
    ratio: number; focal35: number; aperture: number;
    level: 'legacy' | 'limited' | 'full' | 'level3' | 'apple';
    manual: boolean; minIso: number; maxIso: number; minNs: number; maxNs: number;
    /** dioptres of the nearest sharp point, 0 = fixed focus */
    near: number;
    kelvin: boolean; flat: boolean; raw: boolean; ten: boolean; steady: boolean; optical: boolean; torch: boolean;
    minEv: number; maxEv: number; minZoom: number; maxZoom: number; photoW: number; photoH: number;
    videos: VideoChoice[]; slow: { w: number; h: number; fps: number }[];
}
export type Skill = 'series' | 'trace' | 'over' | 'pano' | 'together' | 'cuts' | 'frames';
export interface PhoneFacts { phone: string; system: string; lenses: LensFacts[]; /** cameras that surely work together */ pairs: string[][]; pairsKnown: boolean; /** what this engine has learnt; the screens hide the rest */ skills?: Skill[] }
export interface Setup {
    lens: string; second?: string; mode: 'photo' | 'video' | 'slow' | 'lapse'; width: number; height: number; fps: number; codec: 'h264' | 'hevc';
    /** 0 = chosen by the engine */ mbps: number; /** long side / short side */ shape: number;
    /** frames laid over each other for one photo */ series?: number; /** how much shadows are opened, 0..3 */ lift?: number; /** a long exposure painted from the running picture */ trace?: Trace; seconds?: number;
    steady: boolean; raw: boolean; sound: boolean; flat: boolean; soft: boolean; mirror: boolean; /** seconds */ every: number;
}
/** "together": the first photo answers with "ghost:<file>", the second one makes a single photo of both. */
export type Trace = 'water' | 'lights' | 'crowd' | 'pano' | 'together';
/** A missing value is automatic. */
export interface Hand { iso?: number; ns?: number; focus?: number; kelvin?: number; tint?: number; ev?: number; lockLight?: boolean; lockColour?: boolean; torch?: boolean; /** sharpness is looked for close to the glass */ close?: boolean }
export interface Look { grade?: number[]; zebra?: number; peak?: number; heat?: boolean; levels?: boolean; /** how far the lens is opened, 1.4 / f-number */ melt?: number;
    /** shadow tint rgb, light tint rgb, tint, curve, bloom, halation, colour shift, leak, dust, softness, paper frame, date */ film?: number[]; /** kind, amount, colour */ fx?: number[];
    /** margins left, bottom, right, top as parts of the short side, colour rgb, shape of the picture (0 = free) */ frame?: number[]; layout?: 'pip' | 'round' | 'rows' | 'sides'; x?: number; y?: number; swapped?: boolean }
export interface Sound { on: boolean; clean: boolean; gain: number; device: string }
export interface Stats { kind: 'stats'; iso: number; ns: number; focus: number; sharp: -1 | 0 | 1; levels: number[][]; sound: number[]; mic: string; heat: number; ms?: number; bytes?: number; paused?: boolean; /** part of a long exposure or panorama that is done */ trace?: number; /** how far a panorama has slipped up or down, part of its height */ tilt?: number }
export type StageEvent = Stats
    | { kind: 'ready'; lens: string; width: number; height: number; photoWidth: number; photoHeight: number; photo: boolean; raw: boolean }
    | { kind: 'hold'; hold: number } | { kind: 'tilt'; roll: number; flat: boolean; x: number; y: number }
    | { kind: 'error' | 'sound' | 'one'; message: string } | { kind: 'lost'; message: string; busy: boolean; lens: string } | { kind: 'stopped'; message: string; uris: string[] };
export interface Item { uri: string; name: string; kind: 'video' | 'photo' | 'raw'; at: number; bytes: number; width: number; height: number; ms: number }
/** music: one of the app's tunes or a file; cut: how films pass into each other */
export interface Style { music?: string; loud?: number; own?: number; cut?: string }
export interface Piece { uri: string; from?: number; to?: number; mute?: boolean }

interface Engine {
    ask(what: string[]): Promise<unknown>; granted(what: string): boolean;
    report(): Promise<PhoneFacts>; microphones(): Promise<string[]>;
    focus(x: number, y: number, hold: boolean): void; focusFree(): void;
    photo(flash: string, keep: boolean): Promise<string[]>;
    traceStop(): void; place(lat: number | null, lon: number | null, alt: number | null): void;
    record(): Promise<void>; pause(): Promise<void>; resume(): Promise<void>; stop(): Promise<string[]>;
    list(limit: number): Promise<Item[]>; thumb(uri: string, side: number): Promise<string>; remove(uris: string[]): Promise<number>;
    view(uri: string): Promise<void>; share(uris: string[]): Promise<void>; join(pieces: Piece[], style: Style): Promise<string>; joinStop(): void;
    freeBytes(): number; keys(on: boolean): Promise<void>; load(file: string): Promise<string>; save(file: string, text: string): Promise<void>;
    /** Android only: the app replaces itself. iPhone does not allow it. */
    versionCode(): number; updateGet(url: string, sha256: string): Promise<boolean>; updateInstall(): Promise<void>;
    addListener(name: 'onUpdate', f: (e: { progress?: number; error?: string }) => void): { remove(): void };
    addListener(name: 'onKey', f: (e: { key: string }) => void): { remove(): void };
    addListener(name: 'onJoin', f: (e: { progress: number }) => void): { remove(): void };
}
export const engine = requireNativeModule<Engine>('ProEngine');
export const CameraView = requireNativeView('ProEngine') as ComponentType<ViewProps & {
    setup: Setup; hand: Hand; look: Look; sound: Sound; zoom: number; tilt: boolean; active: boolean; onStage: (e: { nativeEvent: StageEvent }) => void;
}>;
