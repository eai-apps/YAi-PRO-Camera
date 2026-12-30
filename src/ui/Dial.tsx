import { useEffect, useMemo, useRef, useState } from 'react';
import { PanResponder, View } from 'react-native';
import { color, T, touch } from './kit';

const GAP = 11;
/** A ruler under the finger: one line per value, the chosen one stands in the middle. */
export function Dial({ list, at, name, label, onChange }: { list: number[]; at: number; name: (v: number) => string; label: string; onChange: (v: number) => void }) {
    const [width, setWidth] = useState(0), [own, setOwn] = useState<number | null>(null), state = useRef({ at, list, onChange, from: 0, last: at });
    Object.assign(state.current, { list, onChange }); if (own === null) state.current.at = at;
    const clamp = (v: number) => Math.max(0, Math.min(state.current.list.length - 1, v));
    const move = (v: number) => { const s = state.current, next = clamp(v); setOwn(next); s.at = next; const i = Math.round(next); if (i !== s.last) { s.last = i; touch(); s.onChange(s.list[i]); } };
    const pan = useMemo(() => PanResponder.create({
        onStartShouldSetPanResponder: () => true, onMoveShouldSetPanResponder: () => true, onPanResponderTerminationRequest: () => false,
        onPanResponderGrant: () => { state.current.from = state.current.at; state.current.last = Math.round(state.current.at); },
        onPanResponderMove: (_, g) => move(state.current.from - g.dx / GAP),
        onPanResponderRelease: (_, g) => { move(Math.round(state.current.from - g.dx / GAP)); setOwn(null); }, onPanResponderTerminate: () => setOwn(null),
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }), []);
    useEffect(() => { if (own === null) state.current.last = at; }, [at, own]);
    const now = own ?? at, half = Math.ceil(width / 2 / GAP) + 1, first = Math.max(0, Math.floor(now - half)), last = Math.min(list.length - 1, Math.ceil(now + half));
    return <View {...pan.panHandlers} accessible accessibilityRole="adjustable" accessibilityLabel={label} accessibilityValue={{ text: name(list[clamp(Math.round(now))]) }} accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
        onAccessibilityAction={e => onChange(list[clamp(Math.round(now) + (e.nativeEvent.actionName === 'increment' ? 1 : -1))])} onLayout={e => setWidth(e.nativeEvent.layout.width)} style={{ height: 50, overflow: 'hidden' }}>
        <T raw mono size={13} bold tone={color.gold} style={{ textAlign: 'center', height: 18 }}>{name(list[clamp(Math.round(now))])}</T>
        {width > 0 && Array.from({ length: Math.max(0, last - first + 1) }, (_, k) => { const i = first + k, far = Math.abs(i - now); return <View key={i} pointerEvents="none" style={{ position: 'absolute', left: width / 2 + (i - now) * GAP - .75, top: i % 5 ? 28 : 24, width: 1.5, height: i % 5 ? 12 : 18, borderRadius: 1, backgroundColor: '#fff', opacity: Math.max(.08, .75 - far / half * .7) }}/>; })}
        <View pointerEvents="none" style={{ position: 'absolute', left: width / 2 - 1, top: 20, width: 2, height: 26, borderRadius: 1, backgroundColor: color.gold }}/>
    </View>;
}
