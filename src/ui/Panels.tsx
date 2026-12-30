import type React from 'react';
import { useState } from 'react';
import { Linking, ScrollView, View } from 'react-native';
import { SvgXml } from 'react-native-svg';
import Ionicons from '@expo/vector-icons/Ionicons';
import type { Hand, LensFacts, PhoneFacts } from '../../modules/pro-engine';
import { apertureName, apertures, effects, evList, frames, evName, filmShutter, filters, focusList, focusName, isoList, kelvinList, nearest, openOf, retros, scenesOf, shutterList, shutterName } from '../logic';
import { readStats, useReading } from '../meters';
import type { Layout, Settings } from '../settings';
import { tr } from '../i18n';
import { bodies } from './bodies';
import { poses, poseSvg } from './poses';
import { Chip, Chips, color, Glass, Icon, Round, T, touch } from './kit';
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
const Row = ({ children }: { children: React.ReactNode }) => <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 6, paddingHorizontal: 12 }}>{children}</ScrollView>;
const amounts = Array.from({ length: 21 }, (_, i) => i / 20), hues = Array.from({ length: 24 }, (_, i) => i / 24);
/** Colour, retro cameras and effects: three shelves of one drawer. */
export function FilterRow({ s, patch }: { s: Settings; patch: Patch }) {
    const [shelf, setShelf] = useState<'colour' | 'retro' | 'fx' | 'frame'>(s.retro ? 'retro' : s.effect !== 'none' ? 'fx' : 'colour'), effect = effects.find(e => e.id === s.effect), retro = retros.find(r => r.id === s.retro);
    return <View style={{ gap: 9 }}>
        <View style={{ flexDirection: 'row', justifyContent: 'center', gap: 18 }}>{([['colour', 'Цвет'], ['retro', 'Ретро-камеры'], ['fx', 'Эффекты'], ['frame', 'Рамки']] as const).map(([id, name]) => <Pressable key={id} accessibilityRole="tab" accessibilityLabel={tr(name)} accessibilityState={{ selected: shelf === id }} hitSlop={8} onPress={() => { touch(); setShelf(id); }}><T size={12.5} bold tone={shelf === id ? color.ink : color.faint}>{name}</T><View style={{ height: 2, borderRadius: 1, marginTop: 3, backgroundColor: shelf === id ? color.gold : 'transparent' }}/></Pressable>)}</View>
        {shelf === 'colour' && <Row>{filters.map(f => <Chip key={f.id} label={f.name} on={!s.retro && s.filter === f.id} onPress={() => patch({ filter: f.id, retro: '' })}/>)}</Row>}
        {shelf === 'frame' && <Row>{frames.map(f => { const on = s.frame === f.id, [l = 0, b = 0, r = 0, t = 0, R = .3, G = .3, B = .32, shape = 0] = f.frame, m = 34; return <Pressable key={f.id} accessibilityRole="button" accessibilityLabel={tr(f.name)} accessibilityState={{ selected: on }} onPress={() => { touch(); patch({ frame: f.id }); }} style={{ alignItems: 'center', gap: 5, width: 64 }}><View style={{ width: 40, height: 52, borderRadius: 3, overflow: 'hidden', borderWidth: on ? 2 : 1, borderColor: on ? color.gold : '#FFFFFF40', backgroundColor: `rgb(${R * 255},${G * 255},${B * 255})`, justifyContent: 'center', paddingLeft: l * m, paddingRight: r * m, paddingTop: t * m, paddingBottom: b * m }}><View style={{ backgroundColor: '#6E97B5', ...shape ? { height: shape > 1.9 ? 17 : 32 } : { flex: 1 } }}/></View><T size={10} bold={on} tone={on ? color.gold : color.ink} numberOfLines={1}>{f.name}</T></Pressable>; })}</Row>}
        {shelf === 'retro' && <><Row>{retros.map(r => { const on = s.retro === r.id; return <Pressable key={r.id} accessibilityRole="button" accessibilityLabel={tr(r.name)} accessibilityHint={tr(r.words)} accessibilityState={{ selected: on }} onPress={() => { touch(true); patch({ retro: on ? '' : r.id, filter: 'none' }); }} style={{ width: 98, alignItems: 'center', paddingTop: 5, paddingBottom: 6, borderRadius: 14, borderWidth: 1.4, borderColor: on ? color.gold : '#FFFFFF1F', backgroundColor: on ? '#FFCC2E1F' : '#FFFFFF0D' }}><SvgXml xml={bodies[r.id]} width={84} height={63}/><T size={10.5} bold tone={on ? color.gold : color.ink} numberOfLines={1}>{r.name}</T></Pressable>; })}</Row>
            {retro && <View style={{ flexDirection: 'row', alignItems: 'center', gap: 10, paddingHorizontal: 14 }}><T size={11.5} tone={color.soft} style={{ flex: 1 }}>{retro.words}</T><Pressable accessibilityRole="link" hitSlop={6} onPress={() => { void Linking.openURL(RETRO).catch(() => undefined); }}><T size={11.5} bold tone="#FFD9A8">Больше — в YAi Retro Camera</T></Pressable></View>}</>}
        {shelf === 'fx' && <><Row>{effects.map(e => <Chip key={e.id} label={e.name} on={s.effect === e.id} onPress={() => patch({ effect: e.id })}/>)}</Row>
            {effect && !effect.fixed && <View style={{ paddingHorizontal: 12 }}><Dial key={effect.id} list={amounts} at={nearest(amounts, s.fxAmount)} name={v => tr('Сила {}', `${Math.round(v * 100)}%`)} label={tr('Сила эффекта')} onChange={v => patch({ fxAmount: v })}/></View>}
            {effect?.hue && <View style={{ flexDirection: 'row', justifyContent: 'center', paddingHorizontal: 12 }}>{hues.map((h, i) => { const on = nearest(hues, s.fxHue) === i; return <Pressable key={h} accessibilityRole="button" accessibilityLabel={tr('Цвет {}', i + 1)} accessibilityState={{ selected: on }} onPress={() => { touch(); patch({ fxHue: h }); }} style={{ flex: 1, maxWidth: 24, height: 30, justifyContent: 'center' }}><View style={{ height: on ? 26 : 14, borderRadius: 3, backgroundColor: `hsl(${h * 360}, 85%, 55%)`, borderWidth: on ? 2 : 0, borderColor: '#fff' }}/></Pressable>; })}</View>}</>}
    </View>;
}
/** The aperture of the painted lens, in the numbers photographers know. */
export function MeltRow({ s, patch }: { s: Settings; patch: Patch }) {
    return <View style={{ paddingHorizontal: 12 }}><Dial list={apertures} at={nearest(apertures, 1.4 / Math.max(.05, s.melt))} name={apertureName} label={tr('Диафрагма: размытие фона')} onChange={v => patch({ melt: openOf(v) })}/></View>;
}
export function PoseRow({ s, patch }: { s: Settings; patch: Patch }) {
    const now = poses.find(p => p.id === s.pose);
    return <View style={{ gap: 8 }}><Row><Pressable accessibilityRole="button" accessibilityLabel={tr('Без подсказки')} onPress={() => { touch(); patch({ pose: '' }); }}><Glass on={!now} style={{ width: 58, height: 84, borderRadius: 14, alignItems: 'center', justifyContent: 'center' }}><Ionicons name="close" size={22} color={now ? color.ink : '#000'}/></Glass></Pressable>
        {poses.map(p => { const on = p.id === s.pose; return <Pressable key={p.id} accessibilityRole="button" accessibilityLabel={tr(p.name)} accessibilityState={{ selected: on }} onPress={() => { touch(); patch({ pose: p.id }); }}><Glass style={{ width: p.bodies.length > 1 ? 92 : 62, height: 84, borderRadius: 14, alignItems: 'center', justifyContent: 'center', ...on ? { borderColor: color.gold } : {} }}><SvgXml xml={poseSvg(p, true)} width={p.bodies.length > 1 ? 74 : 40} height={74}/></Glass></Pressable>; })}</Row>
        {now && <T raw size={11.5} tone={color.soft} style={{ textAlign: 'center', paddingHorizontal: 20 }}>{`${tr(now.name)}. ${tr(now.hint)}`}</T>}</View>;
}
export function SceneRow({ s, phone, patch }: { s: Settings; phone: PhoneFacts; patch: Patch }) {
    const all = scenesOf(phone), now = all.find(x => x.id === s.scene);
    return <View style={{ gap: 8 }}><Row>{all.map(x => { const on = x.id === s.scene; return <Pressable key={x.id} accessibilityRole="button" accessibilityLabel={tr(x.name)} accessibilityState={{ selected: on }} onPress={() => { touch(true); patch({ scene: x.id }); }}><Glass on={on} style={{ width: 70, height: 56, borderRadius: 16, alignItems: 'center', justifyContent: 'center', gap: 3 }}><Ionicons name={x.icon as Icon} size={20} color={on ? '#000' : color.ink}/><T size={9.5} bold={on} tone={on ? '#000' : color.ink} numberOfLines={1}>{x.name}</T></Glass></Pressable>; })}</Row>
        {!!now?.words && <T size={11.5} tone={color.soft} style={{ textAlign: 'center', paddingHorizontal: 20 }}>{now.words}</T>}
        {(now?.trace === 'water' || now?.trace === 'lights' || now?.trace === 'crowd') && <View style={{ flexDirection: 'row', justifyContent: 'center', gap: 6 }}>{[2, 4, 8, 15, 30].map(n => <Chip key={n} label={`${n} с`} raw on={s.seconds === n} onPress={() => patch({ seconds: n })}/>)}</View>}</View>;
}
export function DuoRow({ s, patch }: { s: Settings; patch: Patch }) {
    const all: { id: Layout; name: string }[] = [{ id: 'pip', name: 'Окошко' }, { id: 'round', name: 'Кружок' }, { id: 'rows', name: 'Верх и низ' }, { id: 'sides', name: 'Рядом' }];
    return <View style={{ flexDirection: 'row', justifyContent: 'center', gap: 6, alignItems: 'center' }}><Chips>{all.map(l => <Chip key={l.id} label={l.name} on={s.layout === l.id} onPress={() => patch({ layout: l.id })}/>)}</Chips><Round icon="swap-vertical" label="Поменять камеры местами" size={32} onPress={() => patch({ swapped: !s.swapped })}/></View>;
}
