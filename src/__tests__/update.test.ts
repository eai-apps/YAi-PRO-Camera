import { newer } from '../update';
jest.mock('react-native', () => ({ Platform: { OS: 'android' }, AppState: { addEventListener: () => ({ remove() { } }) } }));
jest.mock('../../modules/pro-engine', () => ({ engine: {} }));
const good = { code: 105, version: '0.1.4', notes: ['x'], apk: 'YAi-Pro-Camera.apk', sha256: 'a'.repeat(64) };
test('only a newer and complete description is an update', () => {
    expect(newer(good, 104)).toBe(true);
    expect(newer(good, 105)).toBe(false);
    for (const bad of [null, {}, { ...good, apk: '../x.apk' }, { ...good, sha256: '' }, { ...good, code: '200' }]) expect(newer(bad, 1)).toBe(false);
});
