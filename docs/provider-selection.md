# Provider Selection

## Summary

Transit Board uses Naver Maps for map UI and stop selection, but it does not treat
Naver as the source of real-time transit arrival data. Real-time bus data comes
from public transit providers such as Seoul bus APIs, GBIS, and TAGO.

The primary provider selection key is the selected stop's provider identity, not
the bus operator's region.

Do not infer a provider from the raw stop ID format alone. Seoul ARS IDs and
Gyeonggi display stop numbers can both look like five-digit numbers, such as
`09168` or `07478`.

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

Treat `displayId` as a label, not as a globally meaningful identifier. If Naver
Maps shows a five-digit stop number, the app still needs one of these extra
signals before choosing a data provider:

- provider/source metadata captured by the selection adapter
- administrative area or city selected by the user
- coordinates resolved to a region, then matched against a regional stop API
- a regional stop-search result that returns the provider's canonical ID

If only a five-digit display ID and route number are available, provider
selection is ambiguous and should go through a resolver instead of calling a
provider directly.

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

## Viewport Stop Discovery

Naver Maps should be treated as the map renderer, not the authoritative stop
database. To show selectable bus stops on the map, Transit Board should fetch
nearby stops from public providers and render its own markers on top of the map.

Expected flow:

1. Wait for the Naver Map camera to become idle.
2. Read the current viewport bounds and zoom level.
3. Skip discovery when the zoom level is too low.
4. Resolve the viewport into likely administrative regions.
5. Query provider-specific stop discovery APIs for the visible area.
6. Normalize results into `TransitStopCandidate`.
7. Deduplicate overlapping provider results.
8. Render app-owned markers with provider metadata attached.
9. On marker click, use the attached metadata to load routes and arrivals.

Provider-specific discovery can use different spatial query strategies:

- Seoul may need a city stop dataset/API plus app-side bounds filtering.
- GBIS should use coordinate/radius search when available, then app-side bounds
  filtering.
- TAGO can use coordinate-nearby stop lookup as a national fallback, usually
  after resolving candidate city codes from the viewport.

The shared discovery contract should look roughly like this:

```kotlin
data class MapBounds(
    val southWest: LatLng,
    val northEast: LatLng,
    val center: LatLng,
)

interface StopDiscoveryDataStore {
    suspend fun findStops(bounds: MapBounds): List<TransitStopCandidate>
}

data class TransitStopCandidate(
    val displayName: String,
    val displayId: String,
    val coordinate: LatLng,
    val provider: TransitProvider,
    val providerIds: ProviderStopIds,
    val cityIds: ProviderCityIds,
)
```

Discovery should be throttled and cached:

- Query only on camera idle, not during every camera movement.
- Reuse cached results by map tile/geohash or expanded bounds.
- Refresh only when the viewport moves or zooms enough to matter.
- Limit marker count by zoom level.
- Prefer regional providers over TAGO when duplicate stops overlap.

The intended long-term architecture is:

```text
Naver Map = map rendering and camera interaction
Stop Discovery = visible stop candidates
Provider Resolver = Seoul, GBIS, TAGO routing
Arrival DataStore = real-time route/arrival lookup
```

The first implementation should probably target one region only: Seoul for
Seoul API experiments, or GBIS for Pangyo/Gyeonggi experiments.
