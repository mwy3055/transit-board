# Provider Selection

## Summary

Transit Board uses Naver Maps for map UI and stop selection, but it does not treat
Naver as the source of real-time transit arrival data. Real-time bus data comes
from public transit providers such as Seoul bus APIs, GBIS, and TAGO.

The primary provider selection key is the selected stop's provider identity, not
the bus operator's region.

## Provider Priority

When the user selects a stop and route, keep both display values and provider
metadata in the app model.

- Use Seoul APIs first when the stop has a Seoul ARS ID, such as `09168`.
- Use GBIS first when the stop has a Gyeonggi `stationId`.
- Use TAGO when the stop has a TAGO `nodeId` and the city has a TAGO `cityCode`.
- Keep TAGO as a national fallback, not as the default source for all regions.

This matters because routes can cross administrative boundaries. A Seoul stop can
serve Gyeonggi buses, and a Gyeonggi stop can serve Seoul buses. The stop-owning
system is usually the best first source for arrivals at that stop.

## Selection Model

Naver Maps selection should produce a typed stop selection rather than only
screen text.

The UI can show simple values like city name, route number, stop name, and stop
number. Internally, the selected stop should preserve provider-specific IDs:

- `seoulArsId`
- `seoulStationId`
- `gbisStationId`
- `tagoNodeId`
- `tagoCityCode`

The data layer should not infer provider IDs from arbitrary strings when the
selection flow can preserve the source IDs directly.

## Fallback Strategy

Initial lookup should follow the stop provider. If that provider cannot find the
route or arrival data, later versions may fall back using route/provider metadata.

Expected fallback order:

1. Query the stop-owning provider.
2. If the route is missing, inspect route candidates and provider metadata.
3. Try a compatible regional provider.
4. Try TAGO if `cityCode`, `nodeId`, and route resolution are available.
5. Return an unsupported stop/route error if no provider can resolve the data.

## Implementation Impact

Keep public query models provider-aware:

- `TransitCity` stores display name and provider city IDs.
- `TransitStopRef` stores display ID/name and provider stop IDs.
- `BusStopDataStore` implementations handle one provider each.
- A future router/resolver should choose between Seoul, GBIS, and TAGO stores.

This keeps Naver Maps integration, provider routing, and real-time arrival
queries separate enough to evolve independently.
