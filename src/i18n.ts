import { useSyncExternalStore } from 'react';
import { words } from './words';

/** Russian is the source language: every other one is looked up by the Russian text. */
export type Lang = 'ru' | 'de' | 'en' | 'uk';
export const langs: { id: Lang; label: string }[] = [{ id: 'ru', label: 'Русский' }, { id: 'de', label: 'Deutsch' }, { id: 'en', label: 'English' }, { id: 'uk', label: 'Українська' }];
const order: Lang[] = ['de', 'en', 'uk'];
export function systemLang(tag = (() => { try { return Intl.DateTimeFormat().resolvedOptions().locale; } catch { return 'ru'; } })()): Lang {
    const own = tag.slice(0, 2).toLowerCase();
    return own === 'de' || own === 'en' || own === 'uk' || own === 'ru' ? own : ['be', 'kk', 'ky', 'uz', 'tg', 'hy', 'az', 'ka'].includes(own) ? 'ru' : 'en';
}
let lang: Lang = 'ru';
const listeners = new Set<() => void>();
export function setLanguage(next: Lang) { if (next !== lang) { lang = next; listeners.forEach(f => f()); } }
export const useLanguage = () => useSyncExternalStore(f => { listeners.add(f); return () => { listeners.delete(f); }; }, () => lang, () => lang);
/** "{}" is filled in order. Unknown text stays Russian. */
export function tr(text: string, ...values: (string | number)[]): string {
    const made = lang === 'ru' ? text : words[text]?.[order.indexOf(lang)] ?? text;
    let i = 0;
    return values.length ? made.replace(/\{\}/g, () => String(values[i++] ?? '')) : made;
}
const short: Record<string, [string, string, string]> = { см: ['cm', 'cm', 'см'], мм: ['mm', 'mm', 'мм'], м: ['m', 'm', 'м'], с: ['s', 's', 'с'], Мп: ['MP', 'MP', 'Мп'], дБ: ['dB', 'dB', 'дБ'] };
/** Units after a number: "12 см" is "12 cm" in German. */
export const units = (text: string) => lang === 'ru' ? text : text.replace(/(\d\s?)(см|мм|м|с|Мп|дБ)(?=$|[\s·,])/g, (_, n: string, u: string) => n + short[u][order.indexOf(lang)]);
