import { useCallback, useEffect, useState } from 'react';
import { ActivityIndicator, Alert, FlatList, Image, Pressable, useWindowDimensions, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { engine, Item } from '../../modules/pro-engine';
import { tr } from '../i18n';
import { clock } from '../logic';
import { Button, Chip, color, Page, T, touch } from './kit';

function Cell({ item, side, order, onPress, onLong }: { item: Item; side: number; order: number; onPress: () => void; onLong: () => void }) {
    const [uri, setUri] = useState('');
    useEffect(() => { let on = true; engine.thumb(item.uri, 320).then(u => { if (on) setUri(u); }).catch(() => undefined); return () => { on = false; }; }, [item.uri]);
    return <Pressable accessibilityRole="button" accessibilityLabel={`${tr(item.kind === 'video' ? 'Видео' : 'Фото')} ${item.name}`} accessibilityState={{ selected: order > 0 }} onPress={onPress} onLongPress={onLong} style={{ width: side, height: side, padding: 1 }}><View style={{ flex: 1, backgroundColor: color.card }}>
        {!!uri && <Image source={{ uri }} style={{ flex: 1, opacity: order ? .55 : 1 }}/>}
        {item.kind === 'video' && <T raw mono size={11} bold style={{ position: 'absolute', right: 5, bottom: 4, textShadowColor: '#000', textShadowRadius: 3 }}>{clock(item.ms)}</T>}
        {item.kind === 'raw' && <T raw size={10} bold style={{ position: 'absolute', right: 5, bottom: 4 }}>RAW</T>}
        {order > 0 && <View style={{ position: 'absolute', left: 5, top: 5, minWidth: 21, height: 21, borderRadius: 11, backgroundColor: color.gold, alignItems: 'center', justifyContent: 'center' }}><T raw size={12} bold tone="#000">{order}</T></View>}
    </View></Pressable>;
}
/** Everything this camera has taken. Chosen films are joined in the order they were touched. */
export function Shots({ onClose, onChanged }: { onClose: () => void; onChanged: () => void }) {
    const [items, setItems] = useState<Item[] | null>(null), [picks, setPicks] = useState<string[]>([]), [choosing, setChoosing] = useState(false), [progress, setProgress] = useState(-1);
    const { width } = useWindowDimensions(), insets = useSafeAreaInsets(), room = Math.min(width, 700), columns = room > 560 ? 5 : 3, side = room / columns;
    const read = useCallback(() => engine.list(600).then(setItems).catch(e => { setItems([]); Alert.alert(tr('Не получилось'), String(e?.message ?? e)); }), []);
    useEffect(() => { void read(); const l = engine.addListener('onJoin', e => setProgress(e.progress)); return () => l.remove(); }, [read]);
    const toggle = (uri: string) => { touch(); setPicks(p => p.includes(uri) ? p.filter(u => u !== uri) : [...p, uri]); };
    const chosen = picks.map(u => items?.find(i => i.uri === u)).filter((i): i is Item => !!i), films = chosen.filter(i => i.kind === 'video');
    const done = () => { setChoosing(false); setPicks([]); };
    const fail = (e: unknown) => Alert.alert(tr('Не получилось'), tr(e instanceof Error ? e.message : String(e)));
    const join = async () => { setProgress(0); try { await engine.join(films.map(f => ({ uri: f.uri }))); done(); await read(); onChanged(); } catch (e) { if (!/Остановлено/.test(String(e))) fail(e); } finally { setProgress(-1); } };
    const remove = () => Alert.alert(tr('Удалить выбранное?'), tr('Файлы пропадут и из галереи телефона. Вернуть их нельзя.'), [{ text: tr('Отмена'), style: 'cancel' }, { text: tr('Удалить'), style: 'destructive', onPress: () => { engine.remove(picks).then(n => { if (n < picks.length) Alert.alert(tr('Не получилось'), tr('Удалено {} из {}', n, picks.length)); done(); onChanged(); return read(); }).catch(fail); } }]);
    return <Page title="Снятое" onClose={onClose} fixed right={!!items?.length && <Chip label={choosing ? 'Готово' : 'Выбрать'} on={choosing} onPress={() => choosing ? done() : setChoosing(true)}/>}>
        {!items ? <ActivityIndicator color={color.ink} style={{ marginTop: 60 }}/> : <FlatList data={items} key={columns} numColumns={columns} keyExtractor={i => i.uri} contentContainerStyle={{ paddingBottom: insets.bottom + 90 }} ListEmptyComponent={<T size={14} tone={color.soft} style={{ textAlign: 'center', marginTop: 80 }}>Здесь появится всё, что ты снимешь</T>}
            renderItem={({ item }) => <Cell item={item} side={side} order={picks.indexOf(item.uri) + 1} onPress={() => { if (choosing) toggle(item.uri); else engine.view(item.uri).catch(fail); }} onLong={() => { setChoosing(true); toggle(item.uri); }}/>}/>}
        {choosing && <View style={{ position: 'absolute', left: 0, right: 0, bottom: 0, padding: 12, paddingBottom: insets.bottom + 12, backgroundColor: '#000000E6', gap: 8 }}>
            <T raw size={12} tone={color.soft} style={{ textAlign: 'center' }}>{picks.length ? tr('Выбрано: {}. Видео склеятся по порядку номеров.', picks.length) : tr('Коснись того, что нужно')}</T>
            <View style={{ flexDirection: 'row', gap: 8 }}><Button style={{ flex: 1 }} label="Склеить" icon="film-outline" off={films.length < 2 || films.length !== chosen.length} onPress={() => { void join(); }}/><Button tone="plain" label="Отправить" icon="share-outline" off={!picks.length} onPress={() => { engine.share(picks).catch(fail); }}/><Button tone="red" label="Удалить" icon="trash-outline" off={!picks.length} onPress={remove}/></View></View>}
        {progress >= 0 && <View style={{ position: 'absolute', left: 0, right: 0, top: 0, bottom: 0, backgroundColor: '#000000CC', alignItems: 'center', justifyContent: 'center', gap: 16, padding: 40 }}><T raw size={16} bold>{tr('Склеиваю {}', `${progress}%`)}</T><View style={{ height: 6, alignSelf: 'stretch', borderRadius: 3, backgroundColor: color.press }}><View style={{ width: `${progress}%`, height: 6, borderRadius: 3, backgroundColor: color.gold }}/></View><Button tone="plain" label="Остановить" onPress={() => engine.joinStop()}/></View>}
    </Page>;
}
