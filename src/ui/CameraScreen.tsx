import type React from 'react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, Animated, GestureResponderEvent, Image, Linking, PanResponder, Pressable, ScrollView, StatusBar, StyleSheet, useWindowDimensions, View } from 'react-native';
import Ionicons from '@expo/vector-icons/Ionicons';
import { useKeepAwake } from 'expo-keep-awake';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { CameraView, engine, Look, PhoneFacts, Setup, StageEvent } from '../../modules/pro-engine';
import { tr } from '../i18n';
import { autoMbps, canUltra, filmShutter, isPhoto, mainLens, Mode, modes, modesOf, optical, pairOf, paintOf, scenesOf, phoneFor, slowFor, videoFor, zoomName, zoomRange, zoomSteps } from '../logic';
import { pushStats, pushTilt, useReading } from '../meters';
import { spotName, usePlace } from '../place';
import type { Settings } from '../settings';
import { Button, color, Glass, Icon, Round, T, touch, Turned, Upright } from './kit';
import { Exposure, Histogram, Horizon, RecordClock, Room, SoundMeter, Thirds } from './Meters';
import { SvgXml } from 'react-native-svg';
import { poses, poseSvg } from './poses';
import { DuoRow, FilterRow, MeltRow, PoseRow, ProPanel, SceneRow, ToolRow } from './Panels';

/** How much of a long exposure is gathered. */
function TraceBar() { const part = useReading(r => Math.round((r.trace ?? -1) * 100)); return part < 0 ? null : <View pointerEvents="none" style={{ position: 'absolute', left: 30, right: 30, bottom: 58, height: 4, borderRadius: 2, backgroundColor: '#00000080' }}><View style={{ width: `${part}%`, height: 4, borderRadius: 2, backgroundColor: color.gold }}/></View>; }

const wait = (ms: number) => new Promise<void>(r => setTimeout(r, ms));
const wordsOf = (e: unknown) => e instanceof Error ? e.message.replace(/^.*?: (?=[А-ЯЁ])/s, '') : String(e);
export interface Shared { s: Settings; patch: (p: Partial<Settings>) => void; latest: { current: Settings }; phone: PhoneFacts }

export function CameraScreen({ s, patch, latest, phone: whole, shown, onShots, onSettings, last, onTaken, onBusy }: Shared & { onBusy: (busy: boolean) => void; shown: boolean; onShots: () => void; onSettings: () => void; last: string; onTaken: (uris: string[]) => void }) {
    useKeepAwake();
    const insets = useSafeAreaInsets(), size = useWindowDimensions(), wide = size.width > size.height && size.height > 500;
    const [front, setFront] = useState(true), [again, setAgain] = useState(0), [granted, setGranted] = useState(() => ({ camera: engine.granted('CAMERA'), sound: engine.granted('RECORD_AUDIO') }));
    const [hold, setHold] = useState(0), [ready, setReady] = useState(false), [notice, setNotice] = useState(''), [drawer, setDrawer] = useState<'' | 'filter' | 'preset' | 'scene' | 'pose'>(''), [ghost, setGhost] = useState('');
    const [state, setState] = useState<'idle' | 'busy' | 'on' | 'paused'>('idle'), [counting, setCounting] = useState(0), [shooting, setShooting] = useState(false);
    const [zoom, setZoom] = useState(1), [lensKey, setLensKey] = useState(''), [spot, setSpot] = useState<{ x: number; y: number; locked: boolean; id: number } | null>(null);
    const [area, setArea] = useState({ w: 0, h: 0 }), [free, setFree] = useState(() => engine.freeBytes());
    const filming = state === 'on' || state === 'paused', cancel = useRef(false), flash = useRef(new Animated.Value(0)).current;
    useEffect(() => { onBusy(state !== 'idle' || shooting || counting > 0); }, [state, shooting, counting, onBusy]);
    const say = useCallback((words: string) => { setNotice(words); setTimeout(() => setNotice(n => n === words ? '' : n), 3500); }, []);

    // ---- what the phone is asked for
    const phone = useMemo(() => phoneFor(whole, s.pro || s.mode === 'duo'), [whole, s.pro, s.mode]);
    const available = useMemo(() => modesOf(whole), [whole]);
    const mode: Mode = available.includes(s.mode) ? s.mode : 'photo';
    const pair = mode === 'duo' ? pairOf(phone) : null;
    const main = mode === 'slow' ? phone.lenses.find(l => l.front === s.front && l.slow.length) ?? phone.lenses.find(l => l.slow.length)! : mainLens(phone, mode === 'duo' ? false : s.front);
    const lens = !pair && phone.lenses.find(l => l.key === lensKey && l.front === main.front && (mode !== 'slow' || l.slow.length)) || main;
    const steps = useMemo(() => mode === 'slow' || mode === 'duo' ? [{ zoom: 1, lens: main.key }] : zoomSteps(phone, main.front, s.bad), [phone, main, mode, s.bad]);
    const photo = isPhoto(mode), film = !photo;
    const wanted = videoFor(lens, mode === 'duo' ? 1080 : s.height, mode === 'cinema' ? 24 : mode === 'duo' || mode === 'lapse' ? 30 : s.fps, s.codec);
    // Melting the background of a 4K picture is too much for most phones.
    const video = mode === 'cinema' && wanted.h > 1080 ? videoFor(lens, 1080, 24, s.codec) : wanted, slow = mode === 'slow' ? slowFor(lens, s.slowFps) : undefined;
    const mbps = s.mbps || autoMbps(slow?.w ?? video.w, slow?.h ?? video.h, slow ? slow.fps : video.fps, video.codec === 'hevc');
    const sounds = film && !s.mute && granted.sound;
    const chosen = mode === 'photo' && !s.pro ? scenesOf(whole).find(x => x.id === s.scene) : undefined;
    const setup = useMemo<Setup>(() => ({
        series: chosen?.series, lift: chosen?.lift, trace: chosen?.trace, seconds: s.seconds,
        lens: lens.key, second: pair ? pair[1] : '', mode: mode === 'slow' ? 'slow' : mode === 'lapse' ? 'lapse' : photo ? 'photo' : 'video', width: slow?.w ?? video.w, height: slow?.h ?? video.h, fps: slow?.fps ?? video.fps, codec: video.codec,
        mbps: s.mbps, shape: s.shape, steady: s.steady && lens.steady && mode !== 'duo', raw: s.raw && lens.raw && mode === 'photo' && !chosen?.series && !chosen?.trace, sound: sounds, flat: s.flat && lens.flat && s.pro, soft: s.soft && s.pro, mirror: s.mirror, every: s.every,
    }), [lens, pair?.[1], mode, photo, slow?.w, slow?.h, slow?.fps, video.w, video.h, video.fps, video.codec, s.mbps, s.shape, s.steady, s.raw, sounds, s.flat, s.pro, s.soft, s.mirror, s.every, chosen, s.seconds]);
    const [torch, setTorch] = useState(false), scene = chosen;
    const hand = useMemo(() => {
        const { iso, ns, focus, kelvin, tint, ev } = s.hand, light = torch && lens.torch ? { torch: true } : {};
        if (!s.pro) return { ev: ev ?? scene?.ev, ...scene?.close ? { close: true } : {}, ...light };
        const half = film && s.halfShutter && iso !== undefined ? filmShutter(setup.fps) : undefined;
        return Object.fromEntries(Object.entries({ iso, ns: half ?? ns, focus, kelvin, tint, ev, ...light }).filter(([, v]) => v !== undefined));
    }, [s.hand, s.pro, s.halfShutter, film, setup.fps, torch, lens, scene]);
    const paint = useMemo(() => paintOf(s), [s.filter, s.retro, s.effect, s.fxAmount, s.fxHue, s.frame]);
    const look = useMemo<Look>(() => ({ ...paint, zebra: s.pro ? s.zebra : 0, peak: s.pro && s.peak || scene?.close ? .09 : 0, heat: s.pro && s.heat, levels: s.pro && s.levels, melt: mode === 'portrait' || mode === 'cinema' || scene?.melt ? s.melt : 0, layout: s.layout, x: s.x, y: s.y, swapped: s.swapped }), [paint, scene, s.pro, s.zebra, s.peak, s.heat, s.levels, mode, s.melt, s.layout, s.x, s.y, s.swapped]);
    const sound = useMemo(() => ({ on: granted.sound && (sounds || s.pro && s.meter && film), clean: s.micClean, gain: s.micGain, device: s.micDevice }), [granted.sound, sounds, s.pro, s.meter, film, s.micClean, s.micGain, s.micDevice]);

    // ---- life
    useEffect(() => { const a = AppState.addEventListener('change', v => { setFront(v === 'active'); if (v === 'active') { setGranted({ camera: engine.granted('CAMERA'), sound: engine.granted('RECORD_AUDIO') }); setFree(engine.freeBytes()); } else { cancel.current = true; setReady(false); } }); return () => a.remove(); }, []);
    useEffect(() => { if (!granted.camera) return; if (film && !s.mute && !granted.sound) engine.ask(['RECORD_AUDIO']).then(() => setGranted(g => ({ ...g, sound: engine.granted('RECORD_AUDIO') }))).catch(() => undefined); }, [film, s.mute, granted.camera, granted.sound]);
    useEffect(() => { if (!filming) return; const t = setInterval(() => setFree(engine.freeBytes()), 5000); return () => clearInterval(t); }, [filming]);
    useEffect(() => { setZoom(1); setLensKey(''); setSpot(null); }, [s.front, mode, phone]);
    // The first of two photos is forgotten as soon as something else is shot.
    useEffect(() => { setGhost(''); try { engine.traceStop(); } catch { /* closed */ } }, [scene?.id, s.front, mode]);
    const active = shown && front && granted.camera && again >= 0;
    const allow = async () => { await engine.ask(['CAMERA', 'RECORD_AUDIO']).catch(() => undefined); const now = { camera: engine.granted('CAMERA'), sound: engine.granted('RECORD_AUDIO') }; setGranted(now); if (!now.camera) void Linking.openSettings(); };
    const onStage = (e: { nativeEvent: StageEvent }) => {
        const m = e.nativeEvent;
        if (m.kind === 'stats') pushStats(m);
        else if (m.kind === 'tilt') pushTilt(m);
        else if (m.kind === 'hold') setHold(m.hold);
        else if (m.kind === 'ready') setReady(true);
        else if (m.kind === 'stopped') { setState('idle'); if (m.uris.length) onTaken(m.uris); if (m.message) say(m.message); }
        else if (m.kind === 'lost') {
            setReady(false); say(m.message);
            const broken = phone.lenses.find(l => l.key === m.lens);
            // A lens the maker keeps for himself: remember it and go back to the main one.
            if (broken && (broken.hidden || broken.inner)) { patch({ bad: [...new Set([...latest.current.bad, m.lens])] }); setLensKey(''); setZoom(1); say('Этот объектив закрыт производителем телефона'); }
            setAgain(-1); setTimeout(() => setAgain(n => n < 0 ? 1 : n), 1200);
        } else { say(m.message); if (m.kind === 'one') patch({ mode: 'video' }); }
    };

    const pose = photo && drawer !== 'filter' ? poses.find(p => p.id === s.pose) : undefined;
    const place = usePlace(s.gps && active, () => { patch({ gps: false }); say('Без разрешения место не записать'); });

    // ---- shooting
    const blink = () => { flash.setValue(.85); Animated.timing(flash, { toValue: 0, duration: 260, useNativeDriver: true }).start(); };
    const count = async () => { for (let n = s.timer; n > 0 && !cancel.current; n--) { setCounting(n); touch(); await wait(1000); } setCounting(0); return !cancel.current; };
    const shoot = async () => {
        if (shooting || !ready) return; cancel.current = false; setShooting(true);
        try { if (s.timer && !filming && !await count()) return; touch(true); blink(); if (scene?.trace === 'pano') say('Веди плавно вбок. Нажми ещё раз, когда хватит'); else if (scene?.trace === 'together') { if (ghost) say('Складываю два снимка…'); } else if (scene?.trace) say('Держи телефон неподвижно'); else if (scene?.series) say('Не двигай телефон секунду'); const uris = await engine.photo(scene?.series ? 'off' : s.flash, s.keep);
            if (uris[0]?.startsWith('ghost:')) { setGhost(uris[0].slice(6)); say('Отдай телефон другу и встань рядом. Он совмещает картинку с прозрачной'); return; } setGhost(''); onTaken(uris); } catch (e) { say(wordsOf(e)); } finally { setShooting(false); }
    };
    const burst = useRef(false);
    const shootMany = async () => { if (!photo || shooting || !ready || s.timer || scene?.series || scene?.trace) return; burst.current = true; setShooting(true); let n = 0; const made: string[] = []; try { while (burst.current && n < 30) { touch(); blink(); made.push(...await engine.photo('off', false)); n++; } } catch (e) { say(wordsOf(e)); } finally { setShooting(false); if (made.length) { onTaken(made); say(tr('Серия: {} снимков', n)); } } };
    const record = async () => {
        if (state === 'busy') return; cancel.current = false;
        if (filming) { setState('busy'); touch(true); try { onTaken(await engine.stop()); } catch (e) { say(wordsOf(e)); } finally { setState('idle'); setFree(engine.freeBytes()); } return; }
        if (!ready) return;
        if (free < 500e6) { say('Память заканчивается: освободи место'); return; }
        if (s.timer && !await count()) return;
        setState('busy'); touch(true); try { await engine.record(); setState('on'); } catch (e) { say(wordsOf(e)); setState('idle'); }
    };
    const pause = async () => { try { if (state === 'on') { await engine.pause(); setState('paused'); } else { await engine.resume(); setState('on'); } touch(); } catch (e) { say(wordsOf(e)); } };
    const press = () => { if (counting) { cancel.current = true; return; } if (shooting && scene?.trace && scene.trace !== 'together') { engine.traceStop(); return; } void (photo ? shoot() : record()); };
    const pressRef = useRef(press); pressRef.current = press;
    useEffect(() => { void engine.keys(active && s.keys).catch(() => undefined); }, [active, s.keys]);
    useEffect(() => { const l = engine.addListener('onKey', () => pressRef.current()); return () => l.remove(); }, []);

    // ---- fingers on the picture
    const range = zoomRange(lens, canUltra(whole)), real = optical(phone, main.front).ratio, engineZoom = zoom / (lens.ratio || 1);
    const toZoom = (z: number) => setZoom(Math.max(range[0], Math.min(range[1], z)));
    const small = useRef(false), touchRef = useRef({ zoom: 1, gap: 0, x: 0, y: 0, ev: 0, moved: false, t: 0, timer: undefined as ReturnType<typeof setTimeout> | undefined }), live = useRef({ zoom, toZoom, area, s, patch, pair, spot });
    live.current = { zoom, toZoom, area, s, patch, pair, spot };
    const aim = (locked: boolean) => { const t = touchRef.current, { area: a } = live.current; if (!a.w) return; setSpot({ x: t.x, y: t.y, locked, id: Date.now() }); touch(locked); try { engine.focus(t.x / a.w, t.y / a.h, locked); } catch { /* the camera is just opening */ } };
    const gap = (e: GestureResponderEvent) => { const [a, b] = e.nativeEvent.touches; return a && b ? Math.hypot(a.pageX - b.pageX, a.pageY - b.pageY) : 0; };
    const finger = useMemo(() => PanResponder.create({
        onStartShouldSetPanResponder: () => true, onMoveShouldSetPanResponder: () => true, onPanResponderTerminationRequest: () => false,
        onPanResponderGrant: e => {
            const t = touchRef.current, n = e.nativeEvent, { area: a, s: now, pair: two } = live.current; Object.assign(t, { x: n.locationX, y: n.locationY, moved: false, gap: 0, ev: now.hand.ev ?? 0, zoom: live.current.zoom });
            // The small window of two cameras is carried by the finger.
            const w = a.w * (now.layout === 'round' ? .36 : .32), h = now.layout === 'round' ? w : w * 4 / 3, m = a.w * .045, left = m + (a.w - 2 * m - w) * now.x, top = m + (a.h - 2 * m - h) * now.y;
            small.current = !!two && (now.layout === 'pip' || now.layout === 'round') && t.x > left && t.x < left + w && t.y > top && t.y < top + h;
            t.timer = setTimeout(() => { if (!t.moved && !t.gap && !small.current) { t.moved = true; aim(true); } }, 550);
        },
        onPanResponderMove: (e, g) => {
            const t = touchRef.current, now = live.current, d = gap(e);
            if (d) { if (!t.gap) { t.gap = d; t.zoom = now.zoom; } t.moved = true; now.toZoom(t.zoom * d / t.gap); return; }
            if (t.gap || Math.hypot(g.dx, g.dy) < 8) return; t.moved = true;
            if (small.current) { const w = now.area.w * (now.s.layout === 'round' ? .36 : .32), h = now.s.layout === 'round' ? w : w * 4 / 3, m = now.area.w * .045, one = (v: number) => Math.max(0, Math.min(1, v)); now.patch({ x: one((t.x + g.dx - w / 2 - m) / (now.area.w - 2 * m - w)), y: one((t.y + g.dy - h / 2 - m) / (now.area.h - 2 * m - h)) }); }
            // Light by the finger, as people are used to: up is brighter.
            else if (now.spot && now.s.hand.iso === undefined) now.patch({ hand: { ...now.s.hand, ev: Math.round(Math.max(-3, Math.min(3, t.ev - g.dy / 90)) * 6) / 6 || undefined } });
        },
        onPanResponderRelease: () => { const t = touchRef.current; clearTimeout(t.timer); if (small.current && !t.moved) live.current.patch({ swapped: !live.current.s.swapped }); else if (!t.moved && !live.current.pair) aim(false); small.current = false; },
        onPanResponderTerminate: () => { clearTimeout(touchRef.current.timer); small.current = false; },
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }), []);
    useEffect(() => { if (!spot || spot.locked) return; const t = setTimeout(() => setSpot(p => p?.id === spot.id ? null : p), 4000); return () => clearTimeout(t); }, [spot, s.hand.ev]);
    const freeLight = () => { setSpot(null); try { engine.focusFree(); } catch { /* closed */ } patch({ hand: { ...s.hand, ev: undefined } }); };

    // ---- layout: the picture keeps the shape of what will be saved
    const shape = photo ? s.shape : 16 / 9, turned = size.width > size.height, box = turned ? { w: size.width - (wide ? 330 : 250), h: size.height } : { w: size.width, h: size.height };
    const want = turned ? shape : 1 / shape, w = Math.min(box.w, box.h * want), pic = { width: Math.round(w), height: Math.round(w / want) };
    const roomBelow = size.height - pic.height - insets.top - insets.bottom, topRoom = turned ? 0 : roomBelow > 250 ? insets.top + 46 : roomBelow > 130 ? insets.top : 0;
    const quality = photo ? '' : slow ? `${slow.h === 2160 ? '4K' : slow.h} · ${slow.fps}` : `${video.h === 2160 ? '4K' : video.h} · ${video.fps}`;
    const nextQuality = () => {
        if (slow) { const all = [...new Set(lens.slow.map(v => v.fps))].sort((a, b) => a - b); patch({ slowFps: all[(all.indexOf(slow.fps) + 1) % all.length] }); return; }
        const all = lens.videos.filter(v => [30, 60].includes(v.fps) && v.h !== 1440).sort((a, b) => a.h - b.h || a.fps - b.fps), at = all.findIndex(v => v.h === video.h && v.fps === video.fps), v = all[(at + 1) % all.length]; if (v) patch({ height: v.h, fps: v.fps });
    };
    const flashes = { off: 'flash-off', auto: 'flash-outline', on: 'flash' } as const, bareTop = filming;
    const stars = s.presets.filter(p => p.star && (!p.values.mode || available.includes(p.values.mode)));

    const top = <View style={{ flexDirection: turned ? 'column' : 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: 12, minHeight: 42, gap: 8 }}>
        {bareTop ? <View style={{ flex: 1, flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 10 }}><RecordClock running={state === 'on'}/><Room bytes={free} mbps={mbps}/></View> : <>
            <View style={{ flexDirection: 'row', gap: 8 }}>
                {lens.torch && (photo ? <Round icon={flashes[s.flash]} label="Вспышка" on={s.flash !== 'off'} clear onPress={() => patch({ flash: s.flash === 'off' ? 'auto' : s.flash === 'auto' ? 'on' : 'off' })}/> : <Round icon={torch ? 'flashlight' : 'flashlight-outline'} label="Фонарик" on={torch} clear onPress={() => setTorch(!torch)}/>)}
                <View><Round icon="timer-outline" label="Таймер" on={!!s.timer} clear onPress={() => patch({ timer: s.timer === 0 ? 3 : s.timer === 3 ? 10 : 0 })}/>{!!s.timer && <T raw size={9} bold tone={color.gold} style={{ position: 'absolute', right: 0, bottom: 2 }}>{s.timer}</T>}</View>
            </View>
            {quality ? <Pressable accessibilityRole="button" accessibilityLabel={`${tr('Качество видео')} ${quality}`} onPress={() => { touch(); nextQuality(); }} style={{ backgroundColor: color.glass, borderRadius: 8, paddingHorizontal: 9, height: 26, justifyContent: 'center' }}><T raw mono size={12} bold>{quality}</T></Pressable> : <Exposure/>}
            <View style={{ flexDirection: 'row', gap: 8 }}><Round icon="star-outline" label="Наборы настроек" on={drawer === 'preset'} clear onPress={() => setDrawer(drawer === 'preset' ? '' : 'preset')}/><Round icon="settings-outline" label="Настройки" clear onPress={onSettings}/></View></>}
    </View>;

    const picture = <View style={[pic, { alignSelf: 'center', overflow: 'hidden', borderRadius: turned || topRoom ? 6 : 0, backgroundColor: '#0A0A0A' }]} onLayout={e => setArea({ w: e.nativeEvent.layout.width, h: e.nativeEvent.layout.height })}>
        {granted.camera && <CameraView style={StyleSheet.absoluteFill} setup={setup} hand={hand} look={look} sound={sound} zoom={engineZoom} tilt={s.pro && s.horizon || scene?.id === 'land'} active={active} onStage={onStage}/>}
        <View style={StyleSheet.absoluteFill} {...finger.panHandlers} accessibilityLabel={tr(ready ? 'Видоискатель' : 'Камера открывается')}/>
        {(s.grid || scene?.grid) && <Thirds/>}{(s.pro && s.horizon || scene?.id === 'land') && <Horizon hold={hold}/>}<TraceBar/>
        {!!ghost && <Image source={{ uri: ghost }} style={[StyleSheet.absoluteFill, { opacity: .42 }]} resizeMode="cover"/>}
        {!!ghost && <Pressable accessibilityRole="button" accessibilityLabel={tr('Снять первый кадр заново')} onPress={() => { setGhost(''); engine.traceStop(); }} style={{ position: 'absolute', top: 12 + (turned ? 0 : Math.max(0, insets.top + 46 - topRoom)), alignSelf: 'center' }}><Glass style={{ borderRadius: 12, paddingHorizontal: 11, paddingVertical: 6 }}><T size={11.5} bold>Снять первый кадр заново</T></Glass></Pressable>}
        {!!pose && !filming && <View pointerEvents="none" style={{ position: 'absolute', left: 0, right: 0, top: '7%', bottom: '5%', alignItems: 'center', opacity: .85 }}><Upright style={{ flex: 1, width: '100%' }}><SvgXml xml={poseSvg(pose)} width="100%" height="100%"/></Upright></View>}
        {zoom >= 10 && zoom > real * 1.1 && <View pointerEvents="none" style={{ position: 'absolute', top: 12 + (turned ? 0 : Math.max(0, insets.top + 46 - topRoom)), alignSelf: 'center' }}><Glass style={{ borderRadius: 12, paddingHorizontal: 10, paddingVertical: 4 }}><T raw size={11.5} bold>{tr('Ультразум {}× · цифровой', zoomName(zoom))}</T></Glass></View>}
        {place && <View pointerEvents="none" style={{ position: 'absolute', left: 10, bottom: 10, flexDirection: 'row', alignItems: 'center', gap: 4, maxWidth: '62%', backgroundColor: '#00000059', borderRadius: 9, paddingHorizontal: 7, paddingVertical: 3 }}><Ionicons name="location" size={11} color={color.gold}/><T raw size={10.5} numberOfLines={1}>{spotName(place)}</T></View>}
        {spot && <View pointerEvents="none" style={{ position: 'absolute', left: spot.x - 34, top: spot.y - 34, width: 68, height: 68, borderWidth: 1.2, borderColor: color.gold, borderRadius: 4 }}/>}
        {spot && !!s.hand.ev && <T raw mono size={12} bold tone={color.gold} style={{ position: 'absolute', left: Math.min(area.w - 50, spot.x + 40), top: spot.y - 8 }}>{`☀ ${s.hand.ev > 0 ? '+' : '−'}${Math.abs(s.hand.ev).toFixed(1)}`}</T>}
        <View pointerEvents="box-none" style={{ position: 'absolute', left: 8, top: 8 + (turned ? 0 : Math.max(0, insets.top + 46 - topRoom)), gap: 6 }}>{s.pro && s.levels && <Histogram/>}{s.pro && s.meter && <SoundMeter/>}</View>
        {spot?.locked && <Pressable accessibilityRole="button" accessibilityLabel={tr('Снять фиксацию')} onPress={freeLight} style={{ position: 'absolute', top: 10 + (turned ? 0 : Math.max(0, insets.top + 46 - topRoom)), alignSelf: 'center', backgroundColor: color.gold, borderRadius: 6, paddingHorizontal: 8, paddingVertical: 3 }}><T size={11} bold tone="#000">Фокус и свет закреплены</T></Pressable>}
        {!!counting && <View pointerEvents="none" style={{ ...StyleSheet.absoluteFill as object, alignItems: 'center', justifyContent: 'center' }}><Upright><T raw size={96} bold>{counting}</T></Upright></View>}
        <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFill, { backgroundColor: '#000', opacity: flash }]}/>
        {!!notice && <View pointerEvents="none" style={{ position: 'absolute', bottom: '34%', left: 14, right: 14, alignItems: 'center' }}><View accessibilityLiveRegion="polite" style={{ backgroundColor: '#000000BF', borderRadius: 9, paddingHorizontal: 12, paddingVertical: 7 }}><T size={12.5} style={{ textAlign: 'center' }}>{notice}</T></View></View>}
        {!granted.camera && <View style={{ ...StyleSheet.absoluteFill as object, alignItems: 'center', justifyContent: 'center', gap: 14, padding: 24 }}><Ionicons name="camera-outline" size={44} color={color.soft}/><T size={15} style={{ textAlign: 'center', lineHeight: 21 }}>Чтобы снимать, разреши доступ к камере и микрофону. Снятое остаётся в твоей галерее.</T><Button label="Разрешить" onPress={() => { void allow(); }}/></View>}
    </View>;

    const zooms = <View pointerEvents="box-none" style={{ alignItems: 'center', justifyContent: 'center', minHeight: 42 }}>
        {mode === 'photo' && !s.pro && !filming && <View style={{ position: 'absolute', left: 12 }}><Round icon={(scene?.icon ?? 'sparkles-outline') as Icon} label="Сцены" on={!!scene && scene.id !== 'auto'} size={38} onPress={() => setDrawer(drawer === 'scene' ? '' : 'scene')}/></View>}
        {photo && !s.pro && <View style={{ position: 'absolute', right: 12 }}><Round icon="body-outline" label="Позы" on={!!s.pose} size={38} onPress={() => setDrawer(drawer === 'pose' ? '' : 'pose')}/></View>}
        {steps.length > 1 && <Glass style={{ flexDirection: 'row', gap: 4, borderRadius: 22, padding: 3 }}>{steps.map((p, i) => {
            const next = steps[i + 1], on = zoom >= p.zoom * .97 && (!next || zoom < next.zoom * .97);
            return <Pressable key={p.zoom} accessibilityRole="button" accessibilityLabel={`${tr('Увеличение')} ${zoomName(p.zoom)}`} accessibilityState={{ selected: on }} onPress={() => { touch(); setLensKey(p.lens); setZoom(p.zoom); }} style={{ minWidth: on ? 36 : 29, height: on ? 36 : 29, alignSelf: 'center', borderRadius: 18, alignItems: 'center', justifyContent: 'center', backgroundColor: on ? '#00000073' : 'transparent' }}><Upright><T raw mono size={on ? 12.5 : 11} bold tone={on ? color.gold : color.ink}>{`${zoomName(on ? zoom : p.zoom)}${on ? '×' : ''}`}</T></Upright></Pressable>;
        })}</Glass>}</View>;

    const extra = <View style={{ gap: 8 }}>
        {drawer === 'preset' && !filming && <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 6, paddingHorizontal: 12 }}>{stars.map(p => <Pressable key={p.id} accessibilityRole="button" accessibilityLabel={p.own ? tr(p.name) : p.name} onPress={() => { touch(true); patch(p.values); setDrawer(''); say(tr('Набор «{}» включён', p.own ? tr(p.name) : p.name)); }} style={{ backgroundColor: color.press, borderRadius: 11, paddingHorizontal: 13, height: 36, flexDirection: 'row', alignItems: 'center', gap: 6 }}><Ionicons name="star" size={12} color={color.gold}/><T raw size={13} bold>{p.own ? tr(p.name) : p.name}</T></Pressable>)}</ScrollView>}
        {drawer === 'scene' && mode === 'photo' && !s.pro && !filming && <SceneRow s={s} phone={whole} patch={patch}/>}
        {drawer === 'pose' && photo && !s.pro && <PoseRow s={s} patch={patch}/>}
        {drawer === 'filter' && <FilterRow s={s} patch={patch}/>}
        {mode === 'duo' && <DuoRow s={s} patch={patch}/>}
        {(mode === 'portrait' || mode === 'cinema' || scene?.melt) && !s.pro && drawer !== 'filter' && drawer !== 'pose' && <MeltRow s={s} patch={patch}/>}
        {s.pro && !filming && <ToolRow s={s} patch={patch}/>}
        {s.pro && <ProPanel key={lens.key} s={s} lens={lens} film={film} fps={setup.fps} fast={mode === 'slow'} patch={patch}/>}
    </View>;

    const strip = useRef<React.ComponentRef<typeof ScrollView>>(null), places = useRef<Record<string, { x: number; w: number }>>({}), [stripW, setStripW] = useState(0);
    const centre = useCallback(() => { const p = places.current[mode]; if (p && stripW) strip.current?.scrollTo({ x: p.x + p.w / 2 - stripW / 2, animated: true }); }, [mode, stripW]);
    useEffect(centre, [centre]);
    const modeRow = <ScrollView ref={strip} horizontal showsHorizontalScrollIndicator={false} onLayout={e => setStripW(e.nativeEvent.layout.width)} contentContainerStyle={{ paddingHorizontal: stripW / 2 }} style={{ flexGrow: 0 }}>
        {modes.filter(m => available.includes(m.id)).map(m => <Pressable key={m.id} accessibilityRole="button" accessibilityLabel={tr(m.name)} accessibilityState={{ selected: m.id === mode }} onLayout={e => { places.current[m.id] = { x: e.nativeEvent.layout.x, w: e.nativeEvent.layout.width }; if (m.id === mode) centre(); }} onPress={() => { touch(); patch({ mode: m.id }); }} style={{ paddingHorizontal: 9, height: 30, justifyContent: 'center' }}><T size={12.5} bold={m.id === mode} tone={m.id === mode ? color.gold : color.ink} style={{ textTransform: 'uppercase', letterSpacing: .4 }}>{m.name}</T></Pressable>)}</ScrollView>;

    const flip = () => { if (mode === 'duo') patch({ swapped: !s.swapped }); else patch({ front: !s.front }); };
    const canFlip = phone.lenses.some(l => l.front !== main.front && (mode !== 'slow' || l.slow.length));
    const shutter = <Pressable accessibilityRole="button" accessibilityLabel={tr(photo ? 'Снять фото' : filming ? 'Стоп' : 'Начать запись')} disabled={state === 'busy' || !granted.camera} onPress={press} onLongPress={() => { void shootMany(); }} delayLongPress={380} onPressOut={() => { burst.current = false; }}
        style={({ pressed }) => ({ width: 72, height: 72, borderRadius: 36, borderWidth: 4, borderColor: '#fff', alignItems: 'center', justifyContent: 'center', opacity: ready || filming ? 1 : .45, transform: [{ scale: pressed ? .95 : 1 }] })}>
        {photo ? <View style={{ width: 58, height: 58, borderRadius: 29, backgroundColor: shooting ? '#B9B9BE' : '#fff', alignItems: 'center', justifyContent: 'center' }}>{shooting && !!scene?.trace && scene.trace !== 'together' && <View style={{ width: 22, height: 22, borderRadius: 5, backgroundColor: '#1C1C1E' }}/>}</View> : <View style={filming ? { width: 27, height: 27, borderRadius: 6, backgroundColor: color.red } : { width: 58, height: 58, borderRadius: 29, backgroundColor: color.red }}/>}
    </Pressable>;
    const side = 52;
    const controls = <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: 22 }}>
        <View style={{ width: 100, flexDirection: 'row', alignItems: 'center', gap: 8 }}>{filming ? mode !== 'slow' && <Round icon="camera" label="Фото во время записи" size={side} off={shooting} onPress={() => { void shoot(); }}/> : <>
            <Pressable accessibilityRole="button" accessibilityLabel={tr('Снятое')} onPress={() => { touch(); onShots(); }} style={{ width: side, height: side, borderRadius: 9, overflow: 'hidden', backgroundColor: color.card, alignItems: 'center', justifyContent: 'center' }}>{last ? <Upright><Image source={{ uri: last }} style={{ width: side, height: side }}/></Upright> : <Ionicons name="images-outline" size={21} color={color.soft}/>}</Pressable>
            <Round icon="color-filter-outline" label="Фильтры" on={drawer === 'filter' || s.filter !== 'none' || !!s.retro || s.effect !== 'none' || s.frame !== 'none'} clear size={34} onPress={() => setDrawer(drawer === 'filter' ? '' : 'filter')}/></>}</View>
        {shutter}
        <View style={{ width: 100, flexDirection: 'row', alignItems: 'center', justifyContent: 'flex-end', gap: 8 }}>
            {filming ? <><Round icon="camera-reverse-outline" label="Сменить камеру" size={34} clear off={!canFlip || mode === 'slow'} onPress={flip}/>{mode !== 'slow' && <Round icon={state === 'paused' ? 'play' : 'pause'} label={state === 'paused' ? 'Продолжить' : 'Пауза'} size={side} onPress={() => { void pause(); }}/>}</> : <>
                <Pressable accessibilityRole="button" accessibilityLabel={tr('Ручные настройки')} accessibilityState={{ selected: s.pro }} onPress={() => { touch(); patch({ pro: !s.pro }); }} hitSlop={6} style={{ borderRadius: 7, borderWidth: 1.2, borderColor: s.pro ? color.gold : '#FFFFFF80', backgroundColor: s.pro ? color.gold : 'transparent', paddingHorizontal: 6, height: 23, justifyContent: 'center' }}><T raw size={11} bold tone={s.pro ? '#000' : color.ink}>PRO</T></Pressable>
                <Round icon="camera-reverse-outline" label="Сменить камеру" size={side} off={!canFlip} onPress={flip}/></>}</View>
    </View>;

    const hidden = !shown && { opacity: 0 };
    return <Turned.Provider value={wide ? 0 : hold}><StatusBar hidden/><View style={[StyleSheet.absoluteFill, { backgroundColor: '#000' }, hidden]} pointerEvents={shown ? 'auto' : 'none'}>
        {turned ? <View style={{ flex: 1, flexDirection: 'row' }}><View style={{ flex: 1, justifyContent: 'center' }}>{picture}</View>
            <View style={{ width: wide ? 330 : 250, paddingTop: insets.top + 6, paddingBottom: insets.bottom + 14, paddingRight: insets.right, justifyContent: 'space-between' }}>{top}<View style={{ gap: 14 }}>{zooms}{extra}{!filming && modeRow}{controls}</View></View></View>
            : <View style={{ flex: 1 }}><View style={{ position: 'absolute', top: topRoom, left: 0, right: 0 }}>{picture}</View>
                <View style={{ position: 'absolute', top: 0, left: 0, right: 0, paddingTop: insets.top + 1, paddingBottom: 3, backgroundColor: topRoom < insets.top + 44 ? '#00000099' : 'transparent' }}>{top}</View>
                <View pointerEvents="box-none" style={{ position: 'absolute', bottom: 0, left: 0, right: 0 }}><View pointerEvents="box-none" style={{ paddingBottom: 8 }}>{zooms}</View>
                    <View style={{ gap: 8, paddingTop: 8, paddingBottom: insets.bottom + 12, backgroundColor: '#000000CC' }}>{extra}{!filming && modeRow}{controls}</View></View></View>}
    </View></Turned.Provider>;
}
