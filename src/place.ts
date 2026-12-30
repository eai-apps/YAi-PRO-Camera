import * as Location from 'expo-location';
import { useEffect, useState } from 'react';
import { engine } from '../modules/pro-engine';

export interface Spot { lat: number; lon: number; name: string }
/** Follows the phone only while the person wants the place in the photos. Nothing leaves the phone except the system's own search of the town's name. */
export function usePlace(on: boolean, refused: () => void): Spot | null {
    const [spot, setSpot] = useState<Spot | null>(null);
    useEffect(() => {
        if (!on) { try { engine.place(null, null, null); } catch { /* old engine */ } setSpot(null); return; }
        let over = false, sub: { remove(): void } | undefined, named = { lat: 0, lon: 0 };
        const take = async ({ coords: c }: Location.LocationObject) => {
            if (over) return; engine.place(c.latitude, c.longitude, c.altitude); setSpot(p => ({ lat: c.latitude, lon: c.longitude, name: p?.name ?? '' }));
            if (Math.hypot(c.latitude - named.lat, c.longitude - named.lon) < .003) return; named = { lat: c.latitude, lon: c.longitude };
            const a = (await Location.reverseGeocodeAsync(c).catch(() => []))[0], name = a ? [...new Set([a.city ?? a.subregion, a.district ?? a.street].filter(Boolean))].join(', ') : '';
            if (!over) setSpot(p => p && { ...p, name });
        };
        void (async () => {
            const { granted } = await Location.requestForegroundPermissionsAsync(); if (over) return; if (!granted) { refused(); return; }
            const last = await Location.getLastKnownPositionAsync({ maxAge: 600000 }).catch(() => null); if (last) await take(last);
            const s = await Location.watchPositionAsync({ accuracy: Location.Accuracy.Balanced, timeInterval: 20000, distanceInterval: 20 }, p => { void take(p); }); if (over) s.remove(); else sub = s;
        })().catch(() => undefined);
        return () => { over = true; sub?.remove(); };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [on]);
    return spot;
}
export const spotName = (s: Spot) => s.name || `${s.lat.toFixed(4)}, ${s.lon.toFixed(4)}`;
