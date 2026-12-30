import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { tr } from '../i18n';
import release from '../release.json';
import { install, later, newsSeen, useUpdate } from '../update';
import { Button, color, T } from './kit';

/** Lies over the camera: a downloaded version waiting for one tap, or what the last one brought. */
export function UpdateCard() {
    const u = useUpdate(), insets = useSafeAreaInsets();
    const ready = u.step === 'ready' && !u.later && u.info;
    if (!ready && !u.news) return null;
    const notes = ready ? ready.notes : release.notes;
    return <View style={{ position: 'absolute', left: 12, right: 12, top: insets.top + 56, maxWidth: 500, alignSelf: 'center', backgroundColor: color.card, borderRadius: 16, padding: 16, gap: 10 }}>
        <T raw size={15} bold>{ready ? tr('Обновление до версии {}', ready.version) : tr('Что нового в версии {}', release.version)}</T>
        {notes.map(n => <T key={n} raw size={13} tone={color.soft}>{`• ${n}`}</T>)}
        <View style={{ flexDirection: 'row', gap: 8 }}>
            {ready ? <><Button label="Установить" tone="gold" onPress={install} style={{ flex: 1 }}/><Button label="Позже" onPress={later}/></>
                : <Button label="Понятно" onPress={newsSeen} style={{ flex: 1 }}/>}
        </View>
    </View>;
}
