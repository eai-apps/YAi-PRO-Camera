import { useEffect, useState } from 'react';
import { Linking, Pressable, TextInput, View } from 'react-native';
import Ionicons from '@expo/vector-icons/Ionicons';
import { engine, LensFacts, PhoneFacts } from '../../modules/pro-engine';
import { langs, tr } from '../i18n';
import { canUpdate, check, install, useUpdate } from '../update';
import { autoMbps, mainLens, minutesLeft, pairOf, videoFor, zoomName } from '../logic';
import { Settings, snapshot } from '../settings';
import { Button, Choice, color, Group, Page, Round, T, Toggle, touch } from './kit';
import { RETRO } from './Panels';
const release = require('../release.json') as { version: string };

const Row = ({ name, value }: { name: string; value: string }) => <View style={{ flexDirection: 'row', gap: 12 }}><T size={13} tone={color.soft} style={{ flex: 1 }}>{name}</T><T raw size={13} style={{ flexShrink: 1, textAlign: 'right' }}>{value}</T></View>;
const Link = ({ label, onPress }: { label: string; onPress: () => void }) => <Pressable accessibilityRole="button" accessibilityLabel={tr(label)} onPress={() => { touch(); onPress(); }} style={{ flexDirection: 'row', alignItems: 'center' }}><T size={14} style={{ flex: 1 }}>{label}</T><Ionicons name="chevron-forward" size={16} color={color.faint}/></Pressable>;

/** The honest page: what the maker of this phone lets other apps do, lens by lens. */
export function PhonePage({ phone, bad, onClose }: { phone: PhoneFacts; bad: string[]; onClose: () => void }) {
    const yes = (v: boolean) => tr(v ? 'да' : 'нет'), levels: Record<LensFacts['level'], string> = { legacy: 'начальный', limited: 'ограниченный', full: 'полный', level3: 'наивысший', apple: 'полный' };
    const films = (l: LensFacts) => [...new Set(l.videos.map(v => v.h))].map(h => `${h === 2160 ? '4K' : h}: ${l.videos.filter(v => v.h === h).map(v => v.fps).join(', ')}`).join('\n') || '—';
    return <Page title="Что умеет этот телефон" onClose={onClose}>
        <T size={12.5} tone={color.soft} style={{ marginTop: 6, marginHorizontal: 14, lineHeight: 17 }}>Здесь то, что производитель разрешил другим приложениям. Штатная камера может уметь больше.</T>
        <Group><Row name="Телефон" value={phone.phone}/><Row name="Система" value={phone.system}/><Row name="Две камеры сразу" value={phone.pairsKnown ? yes(!!pairOf(phone)) : tr('неизвестно, приложение попробует')}/></Group>
        {phone.lenses.map(l => <Group key={l.key} title={`${tr(l.front ? 'Передняя' : 'Задняя')} ${zoomName(l.ratio)}× · ${Math.round(l.focal35)} мм · f/${l.aperture.toFixed(1)}`} hint={bad.includes(l.key) ? 'Не открылся: закрыт производителем' : l.hidden ? 'Производитель не объявил этот объектив, но он нашёлся' : undefined}>
            <Row name="Уровень доступа" value={tr(levels[l.level])}/>
            <Row name="Фото" value={`${(l.photoW * l.photoH / 1e6).toFixed(1).replace('.', ',')} Мп`}/>
            <Row name="RAW" value={yes(l.raw)}/>
            <Row name="Видео, кадров в секунду" value={films(l)}/>
            <Row name="Замедленная съёмка" value={l.slow.map(v => `${v.h}: ${v.fps}`).join('\n') || yes(false)}/>
            <Row name="Ручные ISO и выдержка" value={l.manual ? `ISO ${l.minIso}–${l.maxIso}\n${l.minNs < 3e8 ? `1/${Math.round(1e9 / l.minNs)}` : ''} – ${(l.maxNs / 1e9).toFixed(l.maxNs < 1e10 ? 1 : 0).replace('.', ',')} с` : yes(false)}/>
            <Row name="Ручной фокус" value={l.near > 0 ? tr('да, от {} см', Math.round(100 / l.near)) : yes(false)}/>
            <Row name="Баланс белого в кельвинах" value={yes(l.kelvin)}/>
            <Row name="Стабилизация" value={[l.optical && tr('оптическая'), l.steady && tr('электронная')].filter(Boolean).join(', ') || yes(false)}/>
            <Row name="10-битное HDR-видео" value={l.ten ? tr('телефон умеет, приложение пока нет') : yes(false)}/>
        </Group>)}
    </Page>;
}

export function SettingsPage({ s, patch, phone, onClose, onPhone }: { s: Settings; patch: (p: Partial<Settings>) => void; phone: PhoneFacts; onClose: () => void; onPhone: () => void }) {
    const update = useUpdate();
    const lens = mainLens(phone, s.front), [mics, setMics] = useState<string[]>([]), [name, setName] = useState('');
    useEffect(() => { engine.microphones().then(setMics).catch(() => undefined); }, []);
    const real = videoFor(lens, s.height, s.fps, s.codec), rates = [...new Set(lens.videos.filter(v => v.h === real.h).map(v => v.fps))].sort((a, b) => a - b), heights = [...new Set(lens.videos.map(v => v.h))].sort((a, b) => a - b);
    const auto = autoMbps(real.w, real.h, real.fps, real.codec === 'hevc'), bits = s.mbps || auto, minutes = minutesLeft(engine.freeBytes(), bits);
    const micName = (m: string) => m === 'phone' ? tr('Телефон') : m === 'wired' ? tr('Проводной') : m === 'bluetooth' ? 'Bluetooth' : m.replace('usb:', 'USB: ');
    const updateLabel = update.step === 'checking' ? tr('Ищу новую версию…') : update.step === 'loading' ? tr('Скачиваю: {}%', Math.round(update.part * 100))
        : update.step === 'ready' ? tr('Установить версию {}', update.info?.version ?? '') : update.step === 'latest' ? tr('Стоит последняя версия')
        : update.step === 'error' ? tr('Не получилось: {}. Нажми ещё раз', tr(update.error)) : tr('Проверить обновление');
    return <Page title="Настройки" onClose={onClose}>
        <Group title="Видео" hint={tr('Сейчас: {}, около {} МБ в минуту. Места хватит примерно на {} мин.', `${real.h === 2160 ? '4K' : real.h} · ${real.fps} · ${real.codec === 'hevc' ? 'HEVC' : 'H.264'}`, Math.round(bits * 60 / 8), minutes)}>
            <Choice label="Размер" value={real.h} options={heights.map(h => ({ value: h, name: h === 2160 ? '4K' : h === 1440 ? '2K' : String(h), raw: true }))} onChange={height => patch({ height })}/>
            <Choice label="Кадров в секунду" value={real.fps} options={rates.map(f => ({ value: f, name: String(f), raw: true }))} onChange={fps => patch({ fps })}/>
            <Choice label="Кодек" value={real.codec} options={[{ value: 'h264', name: 'H.264', raw: true }, { value: 'hevc', name: 'HEVC (H.265)', raw: true, off: !lens.videos.some(v => v.h === real.h && v.fps === real.fps && v.codecs.includes('hevc')) }]} onChange={codec => patch({ codec })}/>
            <Choice label="Поток, Мбит/с" value={s.mbps} options={[{ value: 0, name: 'Авто' }, ...[20, 50, 80, 120, 200].map(v => ({ value: v, name: String(v), raw: true }))]} onChange={mbps => patch({ mbps })}/>
            <Toggle label="Стабилизация" hint="Немного обрезает края" on={s.steady} off={!lens.steady} onChange={steady => patch({ steady })}/>
            <Choice label="Ускоренная съёмка: кадр каждые" value={s.every} options={[.5, 1, 2, 5, 10, 30].map(v => ({ value: v, name: `${String(v).replace('.', ',')} с`, raw: true }))} onChange={every => patch({ every })}/>
        </Group>
        <Group title="Фото">
            <Choice label="Форма снимка" value={s.shape} options={[{ value: 4 / 3, name: '4:3', raw: true }, { value: 16 / 9, name: '16:9', raw: true }, { value: 1, name: '1:1', raw: true }]} onChange={shape => patch({ shape })}/>
            <Toggle label="Сохранять и RAW (DNG)" hint={lens.raw ? 'Большие файлы для обработки на компьютере' : 'Этот объектив не отдаёт RAW'} on={s.raw && lens.raw} off={!lens.raw} onChange={raw => patch({ raw })}/>
            <Toggle label="Сохранять снимок и без фильтра" on={s.keep} onChange={keep => patch({ keep })}/>
            <Toggle label="Место в снимках" hint="Город виден на экране, координаты пишутся в файл снимка" on={s.gps} onChange={gps => patch({ gps })}/>
            <Toggle label="Зеркальные селфи" hint="Как в видоискателе" on={s.mirror} onChange={mirror => patch({ mirror })}/>
        </Group>
        <Group title="Звук">
            {mics.length > 1 && <Choice label="Микрофон" value={mics.includes(s.micDevice) ? s.micDevice : ''} options={[{ value: '', name: 'Авто' }, ...mics.map(m => ({ value: m, name: micName(m), raw: true }))]} onChange={micDevice => patch({ micDevice })}/>}
            <Choice label="Громкость записи" value={s.micGain} options={[{ value: .5, name: '−6 дБ', raw: true }, { value: 1, name: '0', raw: true }, { value: 2, name: '+6 дБ', raw: true }, { value: 4, name: '+12 дБ', raw: true }]} onChange={micGain => patch({ micGain })}/>
            <Toggle label="Без обработки звука" hint="Если телефон это разрешает" on={s.micClean} onChange={micClean => patch({ micClean })}/>
            <Toggle label="Снимать без звука" on={s.mute} onChange={mute => patch({ mute })}/>
        </Group>
        <Group title="Режим PRO">
            <Toggle label="Правило 180°" hint="Ручная выдержка сама держит половину кадра, движение выглядит как в кино" on={s.halfShutter} onChange={halfShutter => patch({ halfShutter })}/>
            <Toggle label="Плоская картинка" hint={lens.flat ? 'Серая, с запасом для цветокоррекции' : 'Телефон не разрешает менять кривую'} on={s.flat} off={!lens.flat} onChange={flat => patch({ flat })}/>
            <Toggle label="Меньше обработки" hint="Без лишней резкости и сглаживания" on={s.soft} onChange={soft => patch({ soft })}/>
            <Choice label="Зебра с яркости" value={s.zebra} options={[{ value: 0, name: 'Выкл.' }, ...[.7, .8, .95, .99].map(v => ({ value: v, name: `${Math.round(v * 100)}%`, raw: true }))]} onChange={zebra => patch({ zebra })}/>
        </Group>
        <Group title="Наборы настроек" hint="Звёздочка показывает набор над камерой. Новый набор запоминает всё, как настроено сейчас.">
            {s.presets.map(p => <View key={p.id} style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}><Round icon={p.star ? 'star' : 'star-outline'} label="Избранное" on={p.star} clear size={30} onPress={() => patch({ presets: s.presets.map(q => q.id === p.id ? { ...q, star: !q.star } : q) })}/><T raw size={14} style={{ flex: 1 }}>{p.own ? tr(p.name) : p.name}</T><Round icon="trash-outline" label="Удалить набор" clear size={30} tone={color.faint} off={s.presets.length < 2} onPress={() => patch({ presets: s.presets.filter(q => q.id !== p.id) })}/></View>)}
            <View style={{ flexDirection: 'row', gap: 8 }}><TextInput value={name} onChangeText={setName} maxLength={24} placeholder={tr('Название набора')} placeholderTextColor={color.faint} style={{ flex: 1, color: color.ink, backgroundColor: color.press, borderRadius: 10, paddingHorizontal: 12, height: 42, fontSize: 14 }}/><Button label="Запомнить" off={!name.trim()} onPress={() => { patch({ presets: [...s.presets, { id: `own${Date.now()}`, name: name.trim(), star: true, values: snapshot(s) }] }); setName(''); }}/></View>
        </Group>
        <Group title="Приложение">
            <Toggle label="Снимать кнопками громкости" on={s.keys} onChange={keys => patch({ keys })}/>
            <Choice label="Язык" value={s.language} options={[{ value: 'auto', name: 'Как в телефоне' }, ...langs.map(l => ({ value: l.id, name: l.label, raw: true }))]} onChange={language => patch({ language })}/>
            <Link label="Что умеет этот телефон" onPress={onPhone}/>
            <Link label="YAi Retro Camera: плёнка и кассеты" onPress={() => { void Linking.openURL(RETRO).catch(() => undefined); }}/>
            <Row name="Версия" value={release.version}/>
            {canUpdate && <Link label={updateLabel} onPress={() => { if (update.step === 'ready') install(); else void check(true); }}/>}
        </Group>
    </Page>;
}
