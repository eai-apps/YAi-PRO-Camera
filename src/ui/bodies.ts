/** Five cameras drawn for this app. No real model, name or sign is copied. */
const lens = (x: number, y: number, r: number, rim: string, glow: string) => `<circle cx="${x}" cy="${y}" r="${r}" fill="${rim}"/><circle cx="${x}" cy="${y}" r="${r * .86}" fill="#17181B"/><circle cx="${x}" cy="${y}" r="${r * .7}" fill="#2B2D33"/><circle cx="${x}" cy="${y}" r="${r * .56}" fill="url(#g)"/><circle cx="${x}" cy="${y}" r="${r * .26}" fill="#070A12"/><ellipse cx="${x - r * .2}" cy="${y - r * .26}" rx="${r * .17}" ry="${r * .1}" fill="#fff" opacity=".75" transform="rotate(-35 ${x - r * .2} ${y - r * .26})"/><circle cx="${x + r * .22}" cy="${y + r * .24}" r="${r * .06}" fill="${glow}" opacity=".8"/>`;
const glass = (a: string, b: string) => `<radialGradient id="g" cx=".38" cy=".32" r=".8"><stop offset="0" stop-color="${a}"/><stop offset=".55" stop-color="${b}"/><stop offset="1" stop-color="#05060A"/></radialGradient>`;
const fall = (id: string, a: string, b: string) => `<linearGradient id="${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${a}"/><stop offset="1" stop-color="${b}"/></linearGradient>`;
const svg = (defs: string, body: string) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 90"><defs>${defs}</defs><ellipse cx="60" cy="84" rx="46" ry="3.4" fill="#000" opacity=".45"/>${body}</svg>`;
const screws = (list: [number, number][]) => list.map(([x, y]) => `<circle cx="${x}" cy="${y}" r="1.1" fill="#0000004D"/><path d="M${x - .8} ${y}h1.6" stroke="#ffffff66" stroke-width=".35"/>`).join('');

export const bodies: Record<string, string> = {
    // A box that gives the photo out at once.
    moment: svg(glass('#9CC7FF', '#31528F') + fall('b', '#A9DDD2', '#5FA698') + fall('d', '#3A3B40', '#1E1F23'), `
        <path d="M33 62h54v17a2 2 0 0 1-2 2H35a2 2 0 0 1-2-2z" fill="#F7F4EC"/><rect x="37" y="62" width="46" height="13" fill="#6E8FA3"/><path d="M37 75l13-9 9 6 8-5 16 8z" fill="#3F5C4C"/>
        <path d="M24 26c0-8 4-15 12-15h48c8 0 12 7 12 15l5 32c.6 4-1 7-5 7H24c-4 0-5.600-3-5-7z" fill="url(#b)"/><path d="M20 53h80l1 6c.4 4-1 6-5 6H24c-4 0-5.400-2-5-6z" fill="url(#d)"/><rect x="28" y="58" width="64" height="2.600" rx="1.300" fill="#0B0B0D"/>
        ${lens(60, 37, 15.500, '#C9C3B4', '#FFC98A')}
        <rect x="28" y="16" width="19" height="11" rx="2.500" fill="#23242A"/><rect x="29.500" y="17.500" width="16" height="8" rx="1.500" fill="#DDE6EE"/><path d="M31 19h13M31 21.500h13M31 24h13" stroke="#fff" stroke-width=".8"/>
        <rect x="76" y="16" width="15" height="11" rx="2.500" fill="#23242A"/><rect x="78" y="18" width="11" height="7" rx="1.500" fill="#4E6C8C"/><path d="M79 24l5-5" stroke="#fff" stroke-width="1" opacity=".6"/><circle cx="31" cy="42" r="5" fill="#D94A38"/><circle cx="31" cy="41.300" r="3.800" fill="#F0705C"/>`),
    // A little plastic party camera with a date.
    party: svg(glass('#C6B6FF', '#4B3E9E') + fall('b', '#5C6470', '#2A2F38') + fall('d', '#E9EDF2', '#AEB6C2'), `
        <path d="M14 30c0-5 3-8 8-8h20l5-6h30l4 6h17c5 0 8 3 8 8v38c0 6-4 10-10 10H24c-6 0-10-4-10-10z" fill="url(#b)"/><path d="M14 34c22-6 34 2 34 22s-9 22-22 22h-2c-6 0-10-4-10-10z" fill="url(#d)"/><path d="M48 56c0-20-12-28-34-22" stroke="#FF5A8A" stroke-width="1.600" fill="none"/>
        ${lens(63, 51, 19, '#D7DCE4', '#9CFFE1')}
        <rect x="84" y="27" width="19" height="13" rx="3" fill="#14161A"/><rect x="86" y="29" width="15" height="9" rx="2" fill="#F2F6FA"/><path d="M87.500 31h12M87.500 33.500h12M87.500 36h12" stroke="#C3CCD6" stroke-width=".9"/>
        <rect x="53" y="19" width="19" height="9" rx="2.500" fill="#101216"/><rect x="55" y="20.500" width="15" height="6" rx="1.500" fill="#3E5773"/><path d="M57 25.500l5-4" stroke="#fff" stroke-width=".9" opacity=".7"/>
        <rect x="21" y="18.500" width="14" height="4" rx="2" fill="#FF5A8A"/><circle cx="92" cy="49" r="2.200" fill="#FF7A45"/><rect x="85" y="63" width="18" height="7" rx="1.500" fill="#1B120B"/><path d="M88 65v3M91 65v1.500M91 67v1M95 65h2v3M99.500 65v3" stroke="#FF9A3C" stroke-width=".9" fill="none"/>`),
    // A metal rangefinder in green leather.
    gold: svg(glass('#FFD9A0', '#A3602A') + fall('b', '#F3EFE6', '#B9B2A2') + fall('d', '#38574B', '#1D322A'), `
        <rect x="26" y="15" width="13" height="7" rx="2" fill="#CFC8B8"/><path d="M27 17h11M27 19.500h11" stroke="#8F8877" stroke-width=".7"/><rect x="82" y="14" width="15" height="8" rx="2" fill="#CFC8B8"/><path d="M84 14v8M87 14v8M90 14v8M93 14v8" stroke="#8F8877" stroke-width=".7"/><rect x="68" y="17" width="8" height="5" rx="2.500" fill="#E3B34C"/>
        <path d="M12 30c0-5 3-9 8-9h80c5 0 8 4 8 9v40c0 5-3 8-8 8H20c-5 0-8-3-8-8z" fill="url(#b)"/><path d="M12 39h96v26H12z" fill="url(#d)"/><g stroke="#ffffff10" stroke-width=".8"><path d="M12 43h96M12 47h96M12 51h96M12 55h96M12 59h96M12 63h96"/></g>
        <rect x="21" y="26" width="16" height="9" rx="2" fill="#23211C"/><rect x="23" y="27.500" width="12" height="6" rx="1.300" fill="#8A6A3C"/><rect x="51" y="26" width="18" height="8" rx="2" fill="#EDE8DB"/><rect x="83" y="26" width="17" height="9" rx="2" fill="#23211C"/><rect x="85" y="27.500" width="13" height="6" rx="1.300" fill="#46607A"/><path d="M87 32.500l5-4" stroke="#fff" stroke-width=".9" opacity=".7"/>
        ${lens(60, 53, 21, '#D9D2C1', '#FFE8B0')}<circle cx="60" cy="53" r="19" fill="none" stroke="#E3B34C" stroke-width=".8" stroke-dasharray="1 2.300"/>${screws([[17, 34], [103, 34], [17, 72], [103, 72]])}`),
    // Two lenses one over the other, for squares in black and white.
    mono: svg(glass('#D8E4F2', '#50606F') + fall('b', '#3B3D43', '#17181B') + fall('d', '#8F949C', '#585C64'), `
        <path d="M41 14l4-9h30l4 9z" fill="#101114"/><path d="M45 5h30l-2 7H47z" fill="#2C2E33"/><path d="M49 7h22l-1 4H50z" fill="#8FA7BC" opacity=".55"/>
        <rect x="34" y="13" width="52" height="68" rx="5" fill="url(#b)"/><rect x="39" y="17" width="42" height="60" rx="4" fill="url(#d)"/><rect x="41" y="19" width="38" height="56" rx="3" fill="#24262B"/>
        ${lens(60, 32, 11.500, '#B9BEC7', '#fff')}${lens(60, 58, 15, '#C9CED6', '#D7ECFF')}<circle cx="60" cy="58" r="13.700" fill="none" stroke="#fff" stroke-width=".6" stroke-dasharray=".7 2" opacity=".7"/>
        <rect x="86" y="42" width="6" height="16" rx="2" fill="#6C7079"/><path d="M92 50h9" stroke="#A4A9B2" stroke-width="2.600"/><circle cx="102" cy="50" r="3.600" fill="#1B1C20"/><circle cx="102" cy="50" r="2" fill="#4A4D54"/><rect x="27" y="30" width="7" height="13" rx="2" fill="#6C7079"/><path d="M28 33h5M28 36h5M28 39h5" stroke="#33353A" stroke-width=".8"/><circle cx="45" cy="71" r="2" fill="#C8463A"/><rect x="70" y="69.500" width="7" height="3" rx="1.500" fill="#A4A9B2"/>`),
    // A home film camera with a pistol grip.
    eight: svg(glass('#FFB48A', '#8A3B2A') + fall('b', '#D9A441', '#9A6A1F') + fall('d', '#4A3626', '#241910'), `
        <path d="M62 60h16l5 19a3 3 0 0 1-3 3H68a3 3 0 0 1-3-2z" fill="url(#d)"/><path d="M66 65h13M67 69h13M68 73h13M69 77h13" stroke="#ffffff1F" stroke-width="1"/><path d="M58 60h6v6a4 4 0 0 1-4 3z" fill="#1A1A1D"/>
        <rect x="40" y="20" width="62" height="41" rx="7" fill="url(#b)"/><rect x="46" y="26" width="50" height="29" rx="4" fill="url(#d)"/><rect x="50" y="8" width="44" height="11" rx="4" fill="#26272B"/><rect x="90" y="9.500" width="10" height="8" rx="3" fill="#111214"/><rect x="48" y="10" width="5" height="7" rx="1.500" fill="#6E8FA8"/><rect x="60" y="18" width="24" height="4" fill="#1C1D20"/>
        <circle cx="80" cy="40.500" r="11" fill="#D9A441"/><circle cx="80" cy="40.500" r="9.300" fill="#2A1D12"/><circle cx="80" cy="40.500" r="2" fill="#D9A441"/><g fill="#D9A441"><circle cx="80" cy="34.600" r="2"/><circle cx="85.600" cy="38.700" r="2"/><circle cx="83.500" cy="45.300" r="2"/><circle cx="76.500" cy="45.300" r="2"/><circle cx="74.400" cy="38.700" r="2"/></g>
        <path d="M50 47h12M50 50.500h9" stroke="#D9A441" stroke-width="1.300"/><circle cx="54" cy="35" r="4" fill="#C8463A"/><circle cx="54" cy="34.300" r="2.900" fill="#EE7060"/>
        <rect x="22" y="27" width="20" height="27" rx="3" fill="#2B2C31"/><path d="M26 27v27M30 27v27M34 27v27M38 27v27" stroke="#4A4C53" stroke-width="1"/>${lens(24, 40.500, 14.500, '#C9A04A', '#FFE3B0')}${screws([[44, 24], [98, 24], [44, 57], [98, 57]])}`),
};
