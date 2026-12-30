import React, { createContext, useContext, useEffect, useRef } from 'react';
import { Animated, BackHandler, Easing, Pressable, ScrollView, StyleProp, StyleSheet, Switch, Text, TextProps, useWindowDimensions, View, ViewStyle } from 'react-native';
import Ionicons from '@expo/vector-icons/Ionicons';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { GlassView, isLiquidGlassAvailable } from 'expo-glass-effect';
import { tr, units, useLanguage } from '../i18n';

export type Icon = React.ComponentProps<typeof Ionicons>['name'];
export const color = { ink: '#FFFFFF', soft: '#A5A7AD', faint: '#6B6E76', line: '#FFFFFF1F', glass: '#1C1C1EB3', card: '#1C1C1E', press: '#2C2C2E', gold: '#FFCC2E', red: '#FF3B30', ground: '#000000' };
export const touch = (hard = false) => { void Haptics.impactAsync(hard ? Haptics.ImpactFeedbackStyle.Medium : Haptics.ImpactFeedbackStyle.Light).catch(() => undefined); };

/** Small and compact letters; Russian text is translated here, so screens stay readable. */
export function T({ size = 13, bold, tone = color.ink, raw, mono, style, children, ...rest }: TextProps & { size?: number; bold?: boolean; tone?: string; raw?: boolean; mono?: boolean }) {
    useLanguage();
    return <Text {...rest} maxFontSizeMultiplier={1.25} style={[{ color: tone, fontSize: size, fontWeight: bold ? '600' : '400', ...mono ? { fontVariant: ['tabular-nums'] as const } : {} }, style]}>{typeof children === 'string' ? raw ? units(children) : tr(children) : children}</Text>;
}
const liquid = (() => { try { return isLiquidGlassAvailable(); } catch { return false; } })();
const edge = { borderWidth: StyleSheet.hairlineWidth * 2, borderColor: '#FFFFFF33', boxShadow: 'inset 0px 1.2px 1px #FFFFFF59, inset 0px -1px 2px #FFFFFF1A, 0px 3px 10px #00000059' } as const;
/** Real liquid glass where the iPhone has it; elsewhere a clear plate with a lit edge. */
export function Glass({ children, style, on }: { children?: React.ReactNode; style?: StyleProp<ViewStyle>; on?: boolean }) {
    if (liquid) return <GlassView glassEffectStyle="regular" colorScheme="dark" isInteractive tintColor={on ? color.gold : undefined} style={style}>{children}</GlassView>;
    return <View style={[edge, { backgroundColor: on ? color.gold : '#3A3C4266' }, style]}>{children}</View>;
}
/** Buttons stay where they are; what is drawn on them follows the way the phone is held. */
export const Turned = createContext(0);
export function Upright({ children, style }: { children: React.ReactNode; style?: StyleProp<ViewStyle> }) {
    const hold = useContext(Turned), value = useRef(new Animated.Value(0)).current, now = useRef(0);
    useEffect(() => {
        const to = now.current + ((-hold - now.current + 540) % 360 + 360) % 360 - 180;
        now.current = to; Animated.timing(value, { toValue: to, duration: 260, easing: Easing.out(Easing.cubic), useNativeDriver: true }).start();
    }, [hold, value]);
    return <Animated.View style={[{ alignItems: 'center', justifyContent: 'center', transform: [{ rotate: value.interpolate({ inputRange: [-3600, 3600], outputRange: ['-3600deg', '3600deg'] }) }] }, style]}>{children}</Animated.View>;
}
export function Round({ icon, label, on, tone, size = 38, off, clear, onPress, onLongPress }: { icon: Icon; label: string; on?: boolean; tone?: string; size?: number; off?: boolean; clear?: boolean; onPress: () => void; onLongPress?: () => void }) {
    return <Pressable accessibilityRole="button" accessibilityLabel={tr(label)} accessibilityState={{ selected: !!on, disabled: !!off }} disabled={off} hitSlop={5} onPress={() => { touch(); onPress(); }} onLongPress={onLongPress}
        style={({ pressed }) => ({ opacity: off ? .3 : pressed ? .6 : 1, transform: [{ scale: pressed ? .94 : 1 }] })}>
        {(() => { const face = <Upright><Ionicons name={icon} size={size * .52} color={on && !clear ? '#000' : on ? color.gold : tone ?? color.ink}/></Upright>, shape = { width: size, height: size, borderRadius: size / 2, alignItems: 'center', justifyContent: 'center' } as const; return clear ? <View style={shape}>{face}</View> : <Glass on={on} style={shape}>{face}</Glass>; })()}
    </Pressable>;
}
export function Chip({ label, on, raw, off, onPress }: { label: string; on?: boolean; raw?: boolean; off?: boolean; onPress: () => void }) {
    return <Pressable accessibilityRole="button" accessibilityLabel={raw ? label : tr(label)} accessibilityState={{ selected: !!on, disabled: !!off }} disabled={off} onPress={() => { touch(); onPress(); }}
        style={({ pressed }) => ({ paddingHorizontal: 12, minHeight: 32, borderRadius: 16, justifyContent: 'center', backgroundColor: on ? color.gold : '#FFFFFF1A', borderWidth: StyleSheet.hairlineWidth, borderColor: on ? color.gold : '#FFFFFF2E', opacity: off ? .35 : pressed ? .7 : 1 })}>
        <T raw={raw} size={12.5} bold={on} tone={on ? '#000' : color.ink}>{label}</T></Pressable>;
}
export const Chips = ({ children }: { children: React.ReactNode }) => <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 7 }}>{children}</View>;
export function Button({ label, icon, tone = 'gold', off, onPress, style }: { label: string; icon?: Icon; tone?: 'gold' | 'plain' | 'red'; off?: boolean; onPress: () => void; style?: StyleProp<ViewStyle> }) {
    const ink = tone === 'gold' ? '#000' : tone === 'red' ? color.red : color.ink;
    return <Pressable accessibilityRole="button" accessibilityLabel={tr(label)} disabled={off} onPress={() => { touch(); onPress(); }}
        style={({ pressed }) => [{ minHeight: 42, borderRadius: 13, paddingHorizontal: 14, flexDirection: 'row', gap: 7, alignItems: 'center', justifyContent: 'center', backgroundColor: tone === 'gold' ? color.gold : color.press, opacity: off ? .35 : pressed ? .75 : 1 }, style]}>
        {icon && <Ionicons name={icon} size={17} color={ink}/>}<T size={14} bold tone={ink} numberOfLines={1}>{label}</T></Pressable>;
}
export function Group({ title, hint, children }: { title?: string; hint?: string; children: React.ReactNode }) {
    const list = React.Children.toArray(children);
    return <View style={{ marginTop: 18 }}>{!!title && <T size={12} tone={color.soft} style={{ marginLeft: 14, marginBottom: 6 }}>{title}</T>}
        <View style={{ backgroundColor: color.card, borderRadius: 13, overflow: 'hidden' }}>{list.map((c, i) => <View key={i} style={{ borderTopWidth: i ? StyleSheet.hairlineWidth : 0, borderColor: '#FFFFFF26', marginLeft: i ? 14 : 0, paddingLeft: i ? 0 : 14, paddingRight: 14, paddingVertical: 10 }}>{c}</View>)}</View>
        {!!hint && <T size={11.5} tone={color.faint} style={{ marginHorizontal: 14, marginTop: 6, lineHeight: 15 }}>{hint}</T>}</View>;
}
export function Toggle({ label, hint, on, off, onChange }: { label: string; hint?: string; on: boolean; off?: boolean; onChange: (v: boolean) => void }) {
    return <View style={{ flexDirection: 'row', alignItems: 'center', gap: 10, opacity: off ? .4 : 1 }}><View style={{ flex: 1 }}><T size={14}>{label}</T>{!!hint && <T size={11.5} tone={color.faint} style={{ marginTop: 2 }}>{hint}</T>}</View>
        <Switch accessibilityLabel={tr(label)} value={on} disabled={off} onValueChange={v => { touch(); onChange(v); }} trackColor={{ true: color.gold, false: '#39393D' }} thumbColor="#fff" ios_backgroundColor="#39393D"/></View>;
}
export function Choice<V extends string | number>({ label, value, options, onChange }: { label: string; value: V; options: { value: V; name: string; raw?: boolean; off?: boolean }[]; onChange: (v: V) => void }) {
    return <View style={{ gap: 8 }}><T size={14}>{label}</T><Chips>{options.map(o => <Chip key={String(o.value)} label={o.name} raw={o.raw} off={o.off} on={o.value === value} onPress={() => onChange(o.value)}/>)}</Chips></View>;
}
export function Page({ title, onClose, right, children, fixed }: { title: string; onClose: () => void; right?: React.ReactNode; children: React.ReactNode; /** scrolls by itself */ fixed?: boolean }) {
    const insets = useSafeAreaInsets(), { width } = useWindowDimensions(), close = useRef(onClose), rise = useRef(new Animated.Value(0)).current;
    close.current = onClose;
    useEffect(() => { Animated.timing(rise, { toValue: 1, duration: 220, easing: Easing.out(Easing.cubic), useNativeDriver: true }).start(); const s = BackHandler.addEventListener('hardwareBackPress', () => { close.current(); return true; }); return () => s.remove(); }, [rise]);
    const room = { width: Math.min(width, 700), alignSelf: 'center' as const };
    return <Animated.View style={[StyleSheet.absoluteFill, { backgroundColor: color.ground, opacity: rise, transform: [{ translateY: rise.interpolate({ inputRange: [0, 1], outputRange: [40, 0] }) }] }]}>
        <View style={[room, { paddingTop: insets.top + 4, paddingHorizontal: 12, flexDirection: 'row', alignItems: 'center', gap: 10, height: insets.top + 50 }]}><Round icon="chevron-back" label="Назад" size={34} onPress={onClose}/><T size={18} bold style={{ flex: 1 }} numberOfLines={1}>{title}</T>{right}</View>
        {fixed ? <View style={[room, { flex: 1 }]}>{children}</View> : <ScrollView style={{ flex: 1, marginBottom: insets.bottom }} contentContainerStyle={[room, { paddingHorizontal: 14, paddingBottom: 28 }]} keyboardShouldPersistTaps="handled">{children}</ScrollView>}
    </Animated.View>;
}
