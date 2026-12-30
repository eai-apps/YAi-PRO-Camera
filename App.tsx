import { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { engine, PhoneFacts } from './modules/pro-engine';
import { useLanguage } from './src/i18n';
import { useSettings } from './src/settings';
import { CameraScreen } from './src/ui/CameraScreen';
import { Button, T } from './src/ui/kit';
import { PhonePage, SettingsPage } from './src/ui/SettingsPage';
import { Shots } from './src/ui/Shots';
import { UpdateCard } from './src/ui/Updates';
import { startUpdates } from './src/update';

function Main() {
    useLanguage();
    const { settings: s, loaded, update, latest } = useSettings();
    const [phone, setPhone] = useState<PhoneFacts | null>(null), [problem, setProblem] = useState(''), [page, setPage] = useState<'camera' | 'shots' | 'settings' | 'phone'>('camera'), [last, setLast] = useState('');
    const look = useCallback(() => { setProblem(''); engine.report().then(p => { if (p.lenses.length) setPhone(p); else setProblem('Камера телефона не найдена'); }).catch(e => setProblem(String(e?.message ?? e))); }, []);
    const newest = useRef(0);
    const show = useCallback((uri?: string) => { const n = ++newest.current; (uri ? Promise.resolve(uri) : engine.list(1).then(l => l[0]?.uri ?? '')).then(u => u ? engine.thumb(u, 160) : '').then(t => { if (n === newest.current) setLast(t); }).catch(() => undefined); }, []);
    const [filming, setFilming] = useState(false);
    useEffect(() => { look(); show(); }, [look, show]);
    useEffect(() => startUpdates(), []);
    if (!phone || !loaded) return <View style={{ flex: 1, backgroundColor: '#000', alignItems: 'center', justifyContent: 'center', gap: 14, padding: 30 }}>{problem ? <><T size={15} style={{ textAlign: 'center' }}>{problem}</T><Button label="Попробовать ещё раз" onPress={look}/></> : <ActivityIndicator color="#fff"/>}</View>;
    return <View style={{ flex: 1, backgroundColor: '#000' }}>
        <CameraScreen s={s} patch={update} latest={latest} phone={phone} shown={page === 'camera'} last={last} onShots={() => setPage('shots')} onSettings={() => setPage('settings')} onTaken={uris => show(uris[0])} onBusy={setFilming}/>
        {page === 'shots' && <Shots skills={phone.skills} onClose={() => setPage('camera')} onChanged={() => show()}/>}
        {(page === 'settings' || page === 'phone') && <SettingsPage s={s} patch={update} phone={phone} onClose={() => setPage('camera')} onPhone={() => setPage('phone')}/>}
        {page === 'phone' && <PhonePage phone={phone} bad={s.bad} onClose={() => setPage('settings')}/>}
        {page === 'camera' && !filming && <UpdateCard/>}
    </View>;
}
export default function App() { return <SafeAreaProvider><Main/></SafeAreaProvider>; }
