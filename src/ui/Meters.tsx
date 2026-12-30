import React from 'react';
import { StyleSheet, View } from 'react-native';
import { clock, minutesLeft, shutterName } from '../logic';
import { useReading, useStats, useTilt } from '../meters';
import { tr } from '../i18n';
import { color, T } from './kit';

/** Light from black to white; thin coloured lines are red, green and blue. */
export function Histogram() {
    const { levels } = useStats();
    if (levels.length < 4) return null;
    const top = Math.max(1, ...levels[0].slice(1, -1), ...levels[0].map(v => v * .5)), total = levels[0].reduce((a, b) => a + b, 0) || 1;
    const lost = levels[0][levels[0].length - 1] / total > .02, deep = levels[0][0] / total > .08;
    return <View pointerEvents="none" style={s.box}><View style={{ flexDirection: 'row', alignItems: 'flex-end', height: 40, width: 120 }}>
        {levels[0].map((v, i) => <View key={i} style={{ width: 2.5, height: Math.min(40, v / top * 40), backgroundColor: '#FFFFFFD9' }}/>)}
        {[1, 2, 3].map(c => levels[c].map((v, i) => i % 2 ? null : <View key={`${c}${i}`} style={{ position: 'absolute', left: i * 2.5, bottom: Math.min(38, v / top * 40), width: 5, height: 1.5, backgroundColor: ['', '#FF5A50', '#46E06A', '#5AA0FF'][c] }}/>))}
    </View><View style={{ position: 'absolute', left: 3, top: 3, width: 5, height: 5, borderRadius: 3, backgroundColor: deep ? '#5AA0FF' : 'transparent' }}/><View style={{ position: 'absolute', right: 3, top: 3, width: 5, height: 5, borderRadius: 3, backgroundColor: lost ? color.red : 'transparent' }}/></View>;
}
export function SoundMeter() {
    const { sound } = useStats();
    if (!sound.length) return null;
    return <View pointerEvents="none" accessibilityLabel={tr('Уровень звука')} style={[s.box, { gap: 3, width: 132 }]}>{sound.map((db, i) => { const part = Math.max(0, Math.min(1, (db + 60) / 60)); return <View key={i} style={{ height: 5, borderRadius: 2.5, backgroundColor: '#FFFFFF26', overflow: 'hidden' }}>
        <View style={{ width: `${part * 100}%`, height: '100%', backgroundColor: db > -3 ? color.red : db > -12 ? color.gold : '#46E06A' }}/></View>; })}</View>;
}
export function Horizon({ hold }: { hold: number }) {
    const t = useTilt(), level = Math.abs(t.roll) < .7;
    if (t.flat) { const x = Math.max(-40, Math.min(40, t.x * 12)), y = Math.max(-40, Math.min(40, -t.y * 12)), near = Math.hypot(t.x, t.y) < .15; return <View pointerEvents="none" style={s.middle}><View style={s.cross}/><View style={[s.cross, { position: 'absolute', transform: [{ translateX: -x }, { translateY: -y }], borderColor: near ? color.gold : '#fff' }]}/></View>; }
    return <View pointerEvents="none" style={[s.middle, { transform: [{ rotate: `${-hold}deg` }] }]}><View style={{ width: 150, height: 1, backgroundColor: '#FFFFFF66' }}/><View style={{ position: 'absolute', width: 90, height: 2, borderRadius: 1, backgroundColor: level ? color.gold : '#fff', transform: [{ rotate: `${-t.roll}deg` }] }}/></View>;
}
export function Thirds() {
    return <View pointerEvents="none" style={StyleSheet.absoluteFill}>{[1, 2].map(i => <React.Fragment key={i}><View style={{ position: 'absolute', left: `${i * 33.333}%`, top: 0, bottom: 0, width: StyleSheet.hairlineWidth, backgroundColor: '#FFFFFF80' }}/><View style={{ position: 'absolute', top: `${i * 33.333}%`, left: 0, right: 0, height: StyleSheet.hairlineWidth, backgroundColor: '#FFFFFF80' }}/></React.Fragment>)}</View>;
}
export function RecordClock({ running }: { running: boolean }) {
    const text = useReading(r => clock(r.ms ?? 0));
    return <View accessibilityLabel={tr('Время записи')} style={{ flexDirection: 'row', alignItems: 'center', gap: 6, backgroundColor: running ? color.red : '#48484A', borderRadius: 7, paddingHorizontal: 9, height: 25 }}><View style={{ width: 7, height: 7, borderRadius: running ? 4 : 1, backgroundColor: '#fff' }}/><T raw mono size={14} bold>{text}</T></View>;
}
/** The way out of trouble before it comes: how much more fits and whether the phone is getting hot. */
export function Room({ bytes, mbps }: { bytes: number; mbps: number }) {
    const heat = useReading(r => r.heat), left = minutesLeft(bytes, mbps);
    return <T raw mono size={11} tone={heat >= 3 || left < 5 ? color.red : color.soft}>{heat >= 3 ? tr('Телефон горячий') : tr('{} мин', left)}</T>;
}
export function Exposure() {
    const iso = useReading(r => r.iso), time = useReading(r => shutterName(r.ns));
    return iso ? <T raw mono size={11} tone={color.soft}>{`ISO ${iso}  ${time}`}</T> : null;
}
const s = StyleSheet.create({
    box: { backgroundColor: '#00000073', borderRadius: 7, padding: 6 },
    middle: { ...StyleSheet.absoluteFill as object, alignItems: 'center', justifyContent: 'center' },
    cross: { width: 26, height: 26, borderRadius: 13, borderWidth: 1.5, borderColor: '#FFFFFF80' },
});
