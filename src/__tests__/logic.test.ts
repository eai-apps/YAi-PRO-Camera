import type { LensFacts, PhoneFacts } from '../../modules/pro-engine';
import { evList, isoList, mainLens, minutesLeft, modesOf, pairOf, phoneFor, shutterList, shutterName, videoFor, zoomRange, zoomSteps, paintOf, retros, scenesOf, filters, effects } from '../logic';
import { defaults, parse } from '../settings';
jest.mock('../../modules/pro-engine', () => ({ engine: {} }));
jest.mock('react', () => ({}));

const lens = (o: Partial<LensFacts>): LensFacts => ({ key: '0', front: false, hidden: false, inner: false, ratio: 1, focal35: 26, aperture: 1.8, level: 'full', manual: true, minIso: 100, maxIso: 6400, minNs: 1e5, maxNs: 3.2e10, near: 10, kelvin: true, flat: true, raw: true, ten: false, steady: true, optical: true, torch: true, minEv: -4, maxEv: 4, minZoom: 1, maxZoom: 8, photoW: 4032, photoH: 3024,
    videos: [{ w: 3840, h: 2160, fps: 30, codecs: ['h264', 'hevc'] }, { w: 1920, h: 1080, fps: 30, codecs: ['h264', 'hevc'] }, { w: 1920, h: 1080, fps: 24, codecs: ['h264', 'hevc'] }, { w: 1280, h: 720, fps: 30, codecs: ['h264'] }], slow: [], ...o });
// An old phone in the manner of the Mi 8 (one tele lens that must be asked for) and a newer one with a wide lens behind the main camera.
const old: PhoneFacts = { phone: 'old', system: 'Android 10', pairs: [], pairsKnown: false, lenses: [lens({}), lens({ key: '1', front: true, near: 0 }), lens({ key: '2', hidden: true, ratio: 2 })] };
const wide: PhoneFacts = { phone: 'new', system: 'Android 16', pairs: [['0', '1']], pairsKnown: true, lenses: [lens({ minZoom: .67, slow: [{ w: 1920, h: 1080, fps: 240 }] }), lens({ key: '1', front: true })] };

test('a phone is asked only for what it films', () => {
    expect(videoFor(old.lenses[0], 2160, 60, 'hevc')).toEqual({ w: 3840, h: 2160, fps: 30, codec: 'hevc' });
    expect(videoFor(old.lenses[0], 1080, 24, 'hevc').fps).toBe(24);
    expect(videoFor(old.lenses[0], 720, 60, 'hevc')).toEqual({ w: 1280, h: 720, fps: 30, codec: 'h264' });
    expect(videoFor(lens({ videos: [] }), 2160, 60, 'hevc').h).toBe(720);
});
test('enlargement steps', () => {
    expect(zoomSteps(old, false).map(s => [s.zoom, s.lens])).toEqual([[1, '0'], [2, '2'], [5, '0']]);
    expect(zoomSteps(old, false, ['2']).map(s => [s.zoom, s.lens])).toEqual([[1, '0'], [2, '0'], [5, '0']]);
    expect(zoomSteps(wide, false)[0].zoom).toBeCloseTo(.67);
});
test('modes the phone cannot do are hidden', () => { expect(modesOf(old)).not.toContain('slow'); expect(modesOf(old)).toContain('duo'); expect(modesOf(wide)).toContain('slow'); expect(pairOf({ ...wide, pairs: [] })).toBeNull(); });
test('rulers', () => {
    const l = lens({}); expect(isoList(l)[0]).toBe(100); expect(Math.max(...shutterList(l, 30, true))).toBeCloseTo(1e9 / 30); expect(Math.max(...shutterList(l, 30, false))).toBe(3e10);
    expect(evList(l)).toHaveLength(25); expect(evList(lens({ minEv: 0, maxEv: 0 }))).toEqual([0]); expect(shutterName(1e9 / 48)).toBe('1/48'); expect(shutterName(4e9)).toBe('4″'); expect(minutesLeft(10e9, 20)).toBe(63); expect(minutesLeft(0, 20)).toBe(0);
});
test('broken settings become defaults', () => {
    expect(parse('')).toEqual(defaults); expect(parse('[1]')).toEqual(defaults);
    const s = parse(JSON.stringify({ mode: 'nothing', height: -5, fps: 60, hand: { iso: 200, ns: 'x' }, presets: [{}], codec: 'hevc' }));
    expect(s.mode).toBe('photo'); expect(s.height).toBe(1080); expect(s.fps).toBe(60); expect(s.hand).toEqual({ iso: 200 }); expect(s.presets).toEqual(defaults.presets); expect(s.codec).toBe('hevc');
});
test('iPhone: a group of lenses for everyday, single ones by hand', () => {
    const apple: PhoneFacts = { phone: 'iPhone', system: 'iOS', pairsKnown: true, pairs: [['w', 'f']], lenses: [lens({ key: 'all', virtual: true, manual: false, minZoom: .5 }), lens({ key: 'w', inner: true }), lens({ key: 'u', inner: true, ratio: .5 }), lens({ key: 't', inner: true, ratio: 5 }), lens({ key: 'f', front: true })] };
    expect(zoomSteps(apple, false).map(s => [s.zoom, s.lens])).toEqual([[.5, 'all'], [1, 'all'], [2, 'all'], [5, 'all']]);
    const pro = phoneFor(apple, true); expect(mainLens(pro, false).key).toBe('w'); expect(zoomSteps(pro, false).map(s => [s.zoom, s.lens])).toEqual([[.5, 'u'], [1, 'w'], [2, 'w'], [5, 't']]); expect(pairOf(apple)).toEqual(['w', 'f']);
});
test('ultra zoom and scenes appear only when the engine can', () => {
    const l = { key: '0', front: false, hidden: false, inner: false, ratio: 1, minZoom: 1, maxZoom: 8, videos: [], slow: [] } as never, p = { phone: '', system: '', pairs: [], pairsKnown: true, lenses: [l] };
    expect(zoomSteps(p, false).map(s => s.zoom)).toEqual([1, 2, 5]); expect(zoomSteps({ ...p, skills: ['over'] }, false).map(s => s.zoom)).toEqual([1, 2, 5, 50]);
    expect(zoomRange(l)).toEqual([1, 8]); expect(zoomRange(l, true)).toEqual([1, 50]);
    expect(scenesOf(p).map(s => s.id)).toEqual(['auto', 'object', 'macro']); expect(scenesOf({ ...p, skills: ['series', 'trace'] })).toHaveLength(8); expect(scenesOf({ ...p, skills: ['pano', 'together'] }).map(s => s.id)).toContain('pano');
});
test('paint has the numbers the engine expects', () => {
    expect(retros).toHaveLength(5); for (const f of [...filters, ...retros]) { expect(f.grade).toHaveLength(11); if (f.film) expect(f.film).toHaveLength(16); }
    const s = { filter: 'none', retro: '', effect: 'none', fxAmount: .5, fxHue: 0, frame: 'none' }; expect(paintOf(s)).toEqual({ grade: filters[0].grade }); expect(paintOf({ ...s, retro: 'eight', effect: 'neon' }).fx![0]).toBe(effects.find(e => e.id === 'neon')!.kind);
});
