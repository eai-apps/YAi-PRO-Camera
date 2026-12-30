import { setLanguage, tr, units } from '../i18n';
import { words } from '../words';
import { texts } from './strings';
test('every text has four languages', () => {
    const own = ['Русский', 'Українська'], missing = texts().filter(t => !words[t] && !own.includes(t) && !/^[−+\d]/.test(t) && !['см', 'мм', 'м', 'с', 'Мп', 'дБ'].includes(t));
    expect(missing).toEqual([]);
    for (const [ru, all] of Object.entries(words)) for (const w of all) { expect(w).toBeTruthy(); expect((w.match(/\{\}/g) ?? []).length).toBe((ru.match(/\{\}/g) ?? []).length); }
});
test('numbers and units', () => { setLanguage('de'); expect(tr('Удалено {} из {}', 1, 2)).toBe('1 von 2 gelöscht'); expect(units('Ab 12 см · 26 мм')).toBe('Ab 12 cm · 26 mm'); expect(units('Съёмка с рук')).toBe('Съёмка с рук'); setLanguage('ru'); });
