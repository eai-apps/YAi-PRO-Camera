import { useState } from 'react';
import { Linking, ScrollView, View } from 'react-native';
import type { Hand, LensFacts } from '../../modules/pro-engine';
import { evList, evName, filmShutter, filters, focusList, focusName, isoList, kelvinList, nearest, shutterList, shutterName } from '../logic';
import { readStats, useReading } from '../meters';
import type { Layout, Settings } from '../settings';
import { tr } from '../i18n';
import { Chip, Chips, color, Round, T, touch } from './kit';
import { Dial } from './Dial';
import { Pressable } from 'react-native';

type Patch = (p: Partial<Settings>) => void;
type Tab = 'iso' | 'ns' | 'ev' | 'focus' | 'kelvin';
/** Everything set by hand. A value in white is chosen by the phone, a golden one by the person. */
export function ProPanel({ s, lens, film, fps, fast, patch }: { s: Settings; lens: LensFacts; film: boolean; fps: number; fast: boolean; patch: Patch }) {
    const [tab, setTab] = useState<Tab | null>(null), h = s.hand;
    const iso = useReading(r => r.iso), ns = useReading(r => r.ns), focus = useReading(r => Math.round(r.focus * 20) / 20);
    const set = (v: Partial<Hand>) => patch({ hand: Object.fromEntries(Object.entries({ ...s.hand, ...v }).filter(([, x]) => x !== undefined)) });
    const manual = h.iso !== undefined, light = lens.manual && !fast;
    const tabs: { id: Tab; name: string; value: string; on: boolean; can: boolean }[] = [
        { id: 'iso', name: 'ISO', value: String(h.iso ?? (iso || '—')), on: manual, can: light },
        { id: 'ns', name: 'Выдержка', value: shutterName(h.ns ?? ns), on: manual, can: light },
        { id: 'ev', name: 'Яркость', value: evName(h.ev ?? 0), on: !!h.ev, can: !manual && lens.maxEv > 0 },
        { id: 'focus', name: 'Фокус', value: h.focus === undefined ? 'AF' : focusName(h.focus), on: h.focus !== undefined, can: lens.near > 0 },
        { id: 'kelvin', name: 'Баланс', value: h.kelvin ? `${h.kelvin}K` : 'AWB', on: h.kelvin !== undefined, can: lens.kelvin && !fast },
    ];
    /** By hand means both: the phone cannot choose the one while the person holds the other. */
    const takeLight = (v: Partial<Hand>) => set({ iso: h.iso ?? isoList(lens)[nearest(isoList(lens), readStats().iso || 100)], ns: h.ns ?? shutterList(lens, fps, film)[nearest(shutterList(lens, fps, film), film && s.halfShutter ? filmShutter(fps) : readStats().ns || 1e7)], ...v });
    const dial = () => {
        if (!tab || !tabs.find(t => t.id === tab)?.can) return null;
        const make = (list: number[], now: number, name: (v: number) => string, change: (v: number) => void, auto?: () => void) => <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 10 }}>
            <View style={{ flex: 1 }}><Dial key={tab} list={list} at={nearest(list, now)} name={name} label={tr(tabs.find(t => t.id === tab)!.name)} onChange={change}/></View>
            {auto && <Chip label="Авто" on={!tabs.find(t => t.id === tab)!.on} onPress={auto}/>}</View>;
        if (tab === 'iso') return make(isoList(lens), h.iso ?? iso, String, v => takeLight({ iso: v }), () => set({ iso: undefined, ns: undefined }));
        if (tab === 'ns') return make(shutterList(lens, fps, film), h.ns ?? ns, shutterName, v => { patch({ halfShutter: false }); takeLight({ ns: v }); }, () => set({ iso: undefined, ns: undefined }));
        if (tab === 'ev') return make(evList(lens), h.ev ?? 0, evName, v => set({ ev: v || undefined }), () => set({ ev: undefined }));
        if (tab === 'focus') return make(focusList(lens), h.focus ?? focus, focusName, v => set({ focus: v }), () => set({ focus: undefined }));
        return make(kelvinList, h.kelvin ?? 5200, v => `${v}K`, v => set({ kelvin: v }), () => set({ kelvin: undefined, tint: undefined }));
    };
    return <View style={{ gap: 4 }}>{dial()}
        <View style={{ flexDirection: 'row', justifyContent: 'space-evenly' }}>{tabs.filter(t => t.can || t.id !== 'ev' && t.id !== 'focus').map(t => <Pressable key={t.id} accessibilityRole="button" accessibilityLabel={`${tr(t.name)}, ${t.value}`} accessibilityState={{ selected: tab === t.id, disabled: !t.can }} disabled={!t.can} onPress={() => { touch(); setTab(tab === t.id ? null : t.id); }}
            style={{ alignItems: 'center', minWidth: 58, paddingVertical: 4, borderRadius: 9, backgroundColor: tab === t.id ? '#FFFFFF1F' : 'transparent', opacity: t.can ? 1 : .35 }}><T size={9.5} tone={color.soft}>{t.name}</T><T raw mono size={13} bold tone={t.on ? color.gold : color.ink}>{t.value}</T></Pressable>)}</View>
    </View>;
}
/** Instruments over the picture; none of them gets into the film. */
export function ToolRow({ s, patch }: { s: Settings; patch: Patch }) {
    return <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 6, paddingHorizontal: 12 }}>
        <Chip label="Гистограмма" on={s.levels} onPress={() => patch({ levels: !s.levels })}/>
        <Chip label="Зебра" on={s.zebra > 0} onPress={() => patch({ zebra: s.zebra ? 0 : .95 })}/>
        <Chip label="Резкость" on={s.peak} onPress={() => patch({ peak: !s.peak })}/>
        <Chip label="Карта света" on={s.heat} onPress={() => patch({ heat: !s.heat })}/>
        <Chip label="Звук" on={s.meter} onPress={() => patch({ meter: !s.meter })}/>
        <Chip label="Горизонт" on={s.horizon} onPress={() => patch({ horizon: !s.horizon })}/>
        <Chip label="Сетка" on={s.grid} onPress={() => patch({ grid: !s.grid })}/>
    </ScrollView>;
}
export const RETRO = 'https://yaicam.pages.dev';
export function FilterRow({ s, patch }: { s: Settings; patch: Patch }) {
    return <View style={{ gap: 7 }}>
        {filters.find(f => f.id === s.filter)?.retro && <Pressable accessibilityRole="link" onPress={() => { void Linking.openURL(RETRO).catch(() => undefined); }} style={{ marginHorizontal: 12, padding: 9, borderRadius: 11, backgroundColor: '#4A2C17' }}><T size={12.5} bold tone="#FFD9A8" style={{ textAlign: 'center' }}>Хотите больше — скачайте YAi Retro Camera</T></Pressable>}
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 6, paddingHorizontal: 12 }}>{filters.map(f => <Chip key={f.id} label={f.name} on={s.filter === f.id} onPress={() => patch({ filter: f.id })}/>)}</ScrollView></View>;
}
export function MeltRow({ s, patch }: { s: Settings; patch: Patch }) {
    const list = Array.from({ length: 21 }, (_, i) => i / 20);
    return <View style={{ paddingHorizontal: 12 }}><Dial list={list} at={nearest(list, s.melt)} name={v => tr('Размытие {}', `${Math.round(v * 100)}%`)} label={tr('Размытие фона')} onChange={v => patch({ melt: v })}/></View>;
}
export function DuoRow({ s, patch }: { s: Settings; patch: Patch }) {
    const all: { id: Layout; name: string }[] = [{ id: 'pip', name: 'Окошко' }, { id: 'round', name: 'Кружок' }, { id: 'rows', name: 'Верх и низ' }, { id: 'sides', name: 'Рядом' }];
    return <View style={{ flexDirection: 'row', justifyContent: 'center', gap: 6, alignItems: 'center' }}><Chips>{all.map(l => <Chip key={l.id} label={l.name} on={s.layout === l.id} onPress={() => patch({ layout: l.id })}/>)}</Chips><Round icon="swap-vertical" label="Поменять камеры местами" size={32} onPress={() => patch({ swapped: !s.swapped })}/></View>;
}
