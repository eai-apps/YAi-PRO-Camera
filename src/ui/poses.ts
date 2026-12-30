/**
 * Hints how to stand, drawn for this app. A figure is a set of joints on a field of 100 x 180:
 * head, neck, shoulders, elbows, hands, hips, knees, feet (left ones as the viewer sees them come first).
 */
type P = [number, number];
export interface Body { head: P; r?: number; neck: P; arms: [P, P, P][]; hips: P; legs: [P, P, P][]; skirt?: boolean }
export interface Pose { id: string; name: string; hint: string; bodies: { at: P; k: number; body: Body }[] }
const b = (head: P, neck: P, arms: [P, P, P][], hips: P, legs: [P, P, P][], more: Partial<Body> = {}): Body => ({ head, neck, arms, hips, legs, ...more });

const pocket = b([51, 14], [50, 27], [[[38, 32], [28, 52], [38, 70]], [[62, 32], [72, 52], [62, 70]]], [51, 74], [[[45, 76], [44, 112], [43, 150]], [[57, 76], [62, 112], [68, 148]]]);
const waist = b([48, 14], [50, 27], [[[38, 32], [20, 48], [38, 64]], [[62, 32], [68, 54], [69, 77]]], [50, 73], [[[44, 76], [42, 113], [41, 151]], [[56, 76], [61, 112], [56, 150]]]);
const hair = b([53, 15], [50, 28], [[[38, 33], [32, 55], [37, 76]], [[62, 33], [80, 22], [63, 9]]], [47, 74], [[[41, 77], [43, 114], [44, 152]], [[53, 77], [62, 110], [55, 146]]]);
const crossed = b([50, 14], [50, 27], [[[37, 33], [33, 55], [62, 53]], [[63, 33], [67, 56], [39, 58]]], [50, 75], [[[44, 78], [42, 114], [40, 152]], [[56, 78], [59, 114], [61, 152]]]);
const lean = b([40, 17], [44, 30], [[[34, 36], [30, 58], [42, 72]], [[56, 34], [70, 50], [60, 68]]], [54, 77], [[[49, 80], [44, 116], [40, 153]], [[60, 80], [76, 106], [68, 136]]]);
const step = b([52, 14], [50, 27], [[[39, 32], [26, 50], [22, 72]], [[61, 32], [74, 50], [68, 70]]], [50, 73], [[[45, 76], [32, 108], [20, 144]], [[56, 76], [62, 112], [80, 142]]]);
const back = b([58, 15], [50, 28], [[[38, 34], [29, 54], [33, 76]], [[61, 33], [73, 51], [66, 71]]], [49, 74], [[[43, 77], [39, 113], [41, 151]], [[55, 77], [58, 113], [66, 150]]]);
const sit = b([48, 44], [50, 57], [[[38, 63], [30, 84], [46, 97]], [[62, 63], [71, 86], [60, 100]]], [52, 104], [[[46, 107], [22, 104], [26, 146]], [[58, 107], [80, 112], [74, 151]]]);
const floor = b([42, 66], [46, 79], [[[35, 85], [24, 107], [16, 132]], [[57, 84], [72, 98], [76, 110]]], [52, 126], [[[46, 130], [70, 104], [78, 142]], [[57, 131], [88, 128], [66, 143]]]);
const joy = b([50, 18], [50, 31], [[[38, 35], [24, 16], [16, -4]], [[62, 35], [76, 17], [85, -3]]], [50, 77], [[[44, 80], [30, 104], [40, 132]], [[56, 80], [72, 106], [66, 136]]]);
const near = b([55, 16], [50, 29], [[[38, 34], [32, 57], [36, 78]], [[62, 34], [82, 48], [96, 58]]], [49, 75], [[[43, 78], [41, 114], [40, 152]], [[55, 78], [59, 114], [60, 152]]]);
const hug = b([56, 15], [50, 28], [[[38, 33], [31, 55], [37, 76]], [[62, 33], [80, 40], [98, 43]]], [50, 74], [[[44, 77], [43, 113], [42, 151]], [[56, 77], [58, 113], [60, 151]]]);
const mirror = (x: Body): Body => { const f = ([a, c]: P): P => [100 - a, c], l = (q: [P, P, P][]) => [...q].reverse().map(t => t.map(f) as [P, P, P]); return { ...x, head: f(x.head), neck: f(x.neck), hips: f(x.hips), arms: l(x.arms), legs: l(x.legs) }; };
const one = (body: Body): Pose['bodies'] => [{ at: [50, 90], k: 1, body }];

export const poses: Pose[] = [
    { id: 'pocket', name: 'Руки в карманах', hint: 'Вес на одной ноге, плечи свободны', bodies: one(pocket) },
    { id: 'waist', name: 'Рука на поясе', hint: 'Локоть в сторону, подбородок чуть вниз', bodies: one(waist) },
    { id: 'hair', name: 'Рука у волос', hint: 'Не держи волосы, а легко касайся', bodies: one(hair) },
    { id: 'crossed', name: 'Руки скрещены', hint: 'Для делового портрета: спина прямая', bodies: one(crossed) },
    { id: 'lean', name: 'У стены', hint: 'Обопрись плечом, одну ногу согни', bodies: one(lean) },
    { id: 'step', name: 'На ходу', hint: 'Иди медленно и смотри мимо камеры, снимай серией', bodies: one(step) },
    { id: 'back', name: 'Через плечо', hint: 'Встань боком и поверни только голову', bodies: one(back) },
    { id: 'sit', name: 'Сидя', hint: 'Сядь на край, колени в сторону от камеры', bodies: one(sit) },
    { id: 'floor', name: 'На земле', hint: 'Снимай с уровня глаз, а не сверху', bodies: one(floor) },
    { id: 'joy', name: 'Прыжок', hint: 'Снимай снизу и держи кнопку: выберешь лучший', bodies: one(joy) },
    { id: 'pair', name: 'Вдвоём рядом', hint: 'Головы ближе друг к другу, чем кажется нужным', bodies: [{ at: [30, 92], k: .94, body: hug }, { at: [70, 90], k: 1, body: mirror(hug) }] },
    { id: 'hands', name: 'За руки', hint: 'Немного разойдитесь и посмотрите друг на друга', bodies: [{ at: [4, 92], k: .95, body: near }, { at: [95, 90], k: 1, body: mirror(near) }] },
    { id: 'group', name: 'Компания', hint: 'Высокие в середине, крайние повёрнуты к центру', bodies: [{ at: [8, 98], k: .84, body: waist }, { at: [92, 98], k: .84, body: mirror(waist) }, { at: [35, 92], k: .94, body: pocket }, { at: [66, 91], k: .97, body: crossed }] },
];
const line = (p: P[], w: number) => `<polyline points="${p.map(q => q.join(',')).join(' ')}" fill="none" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round"/>`;
function figure(x: Body, grow: number): string {
    const [l, r] = [x.arms[0][0], x.arms[1][0]], [hl, hr] = [x.legs[0][0], x.legs[1][0]], g = grow * 2;
    const trunk = `<path d="M${l[0]} ${l[1]}Q${x.neck[0]} ${x.neck[1] - 3} ${r[0]} ${r[1]}L${hr[0] + 3} ${hr[1]}Q${x.hips[0]} ${x.hips[1] + 8} ${hl[0] - 3} ${hl[1]}Z" stroke-width="${7 + g}" stroke-linejoin="round"/>`;
    return x.legs.map(q => line(q, 12.5 + g) + line([q[2], [q[2][0] + (q[2][0] < x.hips[0] ? -5 : 5), q[2][1] + 3]], 8 + g)).join('') + trunk + line([[x.neck[0], x.neck[1] + 6], x.head], 9 + g) + x.arms.map(q => line(q, 8.5 + g) + `<circle cx="${q[2][0]}" cy="${q[2][1]}" r="${4.6 + grow}" stroke="none"/>`).join('') + `<ellipse cx="${x.head[0]}" cy="${x.head[1]}" rx="${9 + grow}" ry="${11.5 + grow}" stroke="none"/>`;
}
/** Outline only: the person behind it stays visible. */
export function poseSvg(p: Pose, solid = false): string {
    const wide = p.bodies.length > 1, box = wide ? '-40 -12 180 184' : '0 -12 100 184', put = (q: Pose['bodies'][0], s: string) => `<g transform="translate(${q.at[0] - 50 * q.k} ${q.at[1] - 90 * q.k}) scale(${q.k})">${s}</g>`;
    if (solid) return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${box}">${p.bodies.map((q, i) => `<g fill="${i % 2 ? '#FFFFFF' : '#C9CDD6'}" stroke="${i % 2 ? '#FFFFFF' : '#C9CDD6'}">${put(q, figure(q.body, 0))}</g>`).join('')}</svg>`;
    // A mask cuts the inside out of a slightly larger figure.
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${box}"><defs>${p.bodies.map((q, i) => `<mask id="m${i}" x="-60" y="-30" width="220" height="230" maskUnits="userSpaceOnUse"><rect x="-60" y="-30" width="220" height="230" fill="#fff"/><g fill="#000" stroke="#000">${put(q, figure(q.body, 0))}</g></mask>`).join('')}</defs>${p.bodies.map((q, i) => `<g mask="url(#m${i})"><g fill="#fff" stroke="#fff">${put(q, figure(q.body, 1.1))}</g></g>`).join('')}</svg>`;
}
