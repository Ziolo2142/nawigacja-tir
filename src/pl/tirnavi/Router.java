package pl.tirnavi;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Maps/routing/search provider: TomTom (dark Orbis tiles, truck routing
 * with live traffic, search) when the user saved their own TomTom API key;
 * otherwise OpenStreetMap tiles + Valhalla truck routing + Nominatim.
 * Any TomTom failure falls back to the OSM stack so navigation keeps working.
 */
final class Router {
    private static final String VALHALLA = "https://valhalla1.openstreetmap.de/route";
    private static final String NOMINATIM = "https://nominatim.openstreetmap.org/search";
    private static final String UA = "NawigacjaTIR/0.1 (Android; truck navigation prototype)";

    private Router() {}

    static final class Place {
        final String name;
        final double lat, lon;
        String category = "";   // e.g. company / warehouse / fuel station
        double distanceM = -1;  // from current position, if known
        boolean isPoi;          // company/place vs plain address
        Place(String name, double lat, double lon) {
            this.name = name; this.lat = lat; this.lon = lon;
        }
    }

    static final class Maneuver {
        String instruction = "";
        String verbal = "";
        int type;
        int beginIndex;
        double lengthKm;
    }

    static final class Route {
        final List<double[]> shape = new ArrayList<>(); // [lat, lon]
        final List<Maneuver> maneuvers = new ArrayList<>();
        double lengthKm;
        double timeSec;
        double trafficDelaySec;
        String provider = "OSM";
        boolean hasToll;
        boolean hasHighway;
        /** [startPointIndex, endPointIndex, maxSpeedLimitInKmh] (TomTom). */
        final List<int[]> speedLimits = new ArrayList<>();
        /**
         * Traffic sections: [startIdx, endIdx, level, delaySec]
         * level 1=yellow minor, 2=orange moderate, 3=red major,
         * 4=burgundy stopped/indefinite, 5=road closed.
         */
        final List<int[]> trafficSections = new ArrayList<>();
    }

    interface PlacesCallback {
        void onPlaces(List<Place> places);
        void onError(String message);
    }

    interface RouteCallback {
        /** Main route first, then distinct alternatives (may be just one). */
        void onRoutes(List<Route> routes);
        void onError(String message);
    }

    /**
     * Google-like destination search: company names, warehouses, POIs and
     * addresses in PL/DE, biased toward the current position when known.
     */
    static void searchPlaces(Context ctx, String query,
                             double biasLat, double biasLon, PlacesCallback cb) {
        new Thread(() -> {
            if (Prefs.hasTomtom(ctx)) {
                try {
                    cb.onPlaces(tomtomSearch(ctx, query, biasLat, biasLon));
                    return;
                } catch (Exception ignored) {
                    // fall through to Nominatim
                }
            }
            try {
                String url = NOMINATIM + "?format=json&limit=10&addressdetails=1"
                        + "&namedetails=1&countrycodes=pl,de&accept-language=pl&q="
                        + URLEncoder.encode(query, "UTF-8");
                JSONArray arr = new JSONArray(httpGet(url));
                List<Place> places = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String display = o.optString("display_name");
                    JSONObject names = o.optJSONObject("namedetails");
                    String poiName = names != null ? names.optString("name") : "";
                    Place place = new Place(
                            poiName.isEmpty() ? display : poiName + ", " + display,
                            o.getDouble("lat"), o.getDouble("lon"));
                    place.isPoi = !poiName.isEmpty();
                    place.category = o.optString("type");
                    places.add(place);
                }
                cb.onPlaces(places);
            } catch (Exception e) {
                cb.onError("Błąd wyszukiwania: " + e.getMessage());
            }
        }).start();
    }

    interface ReverseCallback {
        void onPlace(Place place);
        void onError(String message);
    }

    /** Address lookup for a point picked by long-pressing the map. */
    static void reverse(Context ctx, double lat, double lon, ReverseCallback cb) {
        new Thread(() -> {
            if (Prefs.hasTomtom(ctx)) {
                try {
                    cb.onPlace(tomtomReverse(ctx, lat, lon));
                    return;
                } catch (Exception ignored) {
                    // fall through to Nominatim
                }
            }
            try {
                String url = "https://nominatim.openstreetmap.org/reverse"
                        + "?format=json&zoom=16&accept-language=pl&lat=" + lat + "&lon=" + lon;
                JSONObject o = new JSONObject(httpGet(url));
                String name = o.optString("display_name");
                if (name.isEmpty()) {
                    name = String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon);
                }
                cb.onPlace(new Place(name, lat, lon));
            } catch (Exception e) {
                cb.onPlace(new Place(
                        String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon),
                        lat, lon));
            }
        }).start();
    }

    static void route(Context ctx, double fromLat, double fromLon,
                      double toLat, double toLon, RouteCallback cb) {
        new Thread(() -> {
            if (Prefs.hasTomtom(ctx)) {
                try {
                    cb.onRoutes(tomtomRoutes(ctx, fromLat, fromLon, toLat, toLon));
                    return;
                } catch (Exception ignored) {
                    // fall through to Valhalla
                }
            }
            try {
                JSONObject truck = new JSONObject();
                truck.put("height", Prefs.height(ctx));
                truck.put("width", Prefs.width(ctx));
                truck.put("length", Prefs.length(ctx));
                truck.put("weight", Prefs.weight(ctx));
                truck.put("axle_load", Prefs.axleLoad(ctx));
                truck.put("hazmat", Prefs.hazmat(ctx));
                truck.put("top_speed", Prefs.maxSpeed(ctx));
                if (Prefs.avoidTolls(ctx)) truck.put("use_tolls", 0.0);
                truck.put("use_highways", 1.0);
                truck.put("use_ferry", 0.5);

                JSONObject body = new JSONObject();
                JSONArray locations = new JSONArray();
                locations.put(new JSONObject().put("lat", fromLat).put("lon", fromLon));
                locations.put(new JSONObject().put("lat", toLat).put("lon", toLon));
                body.put("locations", locations);
                body.put("costing", "truck");
                body.put("costing_options", new JSONObject().put("truck", truck));
                body.put("directions_options", new JSONObject()
                        .put("language", "pl-PL").put("units", "kilometers"));
                body.put("alternates", 2);

                JSONObject resp = new JSONObject(httpPost(VALHALLA, body.toString()));
                List<Route> routes = new ArrayList<>();
                routes.add(parseValhallaTrip(resp.getJSONObject("trip")));
                JSONArray alternates = resp.optJSONArray("alternates");
                if (alternates != null) {
                    for (int i = 0; i < alternates.length(); i++) {
                        JSONObject altTrip = alternates.getJSONObject(i)
                                .optJSONObject("trip");
                        if (altTrip != null) routes.add(parseValhallaTrip(altTrip));
                    }
                }
                cb.onRoutes(distinctRoutes(routes));
            } catch (Exception e) {
                cb.onError("Nie udało się wyznaczyć trasy: " + e.getMessage());
            }
        }).start();
    }

    private static Route parseValhallaTrip(JSONObject trip) throws Exception {
                JSONObject summary = trip.getJSONObject("summary");
                Route route = new Route();
                route.lengthKm = summary.optDouble("length");
                route.timeSec = summary.optDouble("time");
                route.hasToll = summary.optBoolean("has_toll");
                route.hasHighway = summary.optBoolean("has_highway");

                JSONArray legs = trip.getJSONArray("legs");
                for (int i = 0; i < legs.length(); i++) {
                    JSONObject leg = legs.getJSONObject(i);
                    List<double[]> pts = decodePolyline6(leg.getString("shape"));
                    int offset = route.shape.size();
                    route.shape.addAll(pts);
                    JSONArray mans = leg.getJSONArray("maneuvers");
                    for (int j = 0; j < mans.length(); j++) {
                        JSONObject m = mans.getJSONObject(j);
                        Maneuver man = new Maneuver();
                        man.instruction = m.optString("instruction");
                        man.verbal = m.optString("verbal_pre_transition_instruction",
                                man.instruction);
                        man.type = m.optInt("type");
                        man.beginIndex = offset + m.optInt("begin_shape_index");
                        man.lengthKm = m.optDouble("length");
                        route.maneuvers.add(man);
                    }
                }
                return route;
    }

    /** Drop near-identical alternatives (same length and time). */
    private static List<Route> distinctRoutes(List<Route> routes) {
        List<Route> out = new ArrayList<>();
        for (Route r : routes) {
            boolean duplicate = false;
            for (Route kept : out) {
                if (Math.abs(kept.lengthKm - r.lengthKm) < 0.5
                        && Math.abs(kept.timeSec - r.timeSec) < 60) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) out.add(r);
        }
        return out;
    }

    static final class Poi {
        String name = "";
        double lat, lon;
        boolean fuel;          // true = fuel station, false = parking
        double alongMeters;    // distance from route start (filled by UI)
        int detourSec;
    }

    interface PoisCallback {
        void onPois(List<Poi> pois);
        void onError(String message);
    }

    /** Fuel stations and parkings along the route (TomTom Along Route Search). */
    static void poisAlongRoute(Context ctx, List<double[]> shape, PoisCallback cb) {
        new Thread(() -> {
            if (!Prefs.hasTomtom(ctx)) {
                cb.onError("Parkingi i stacje na pasku trasy wymagają klucza TomTom");
                return;
            }
            try {
                // Sample the route to at most ~80 points for the request.
                JSONArray points = new JSONArray();
                int step = Math.max(1, shape.size() / 80);
                for (int i = 0; i < shape.size(); i += step) {
                    points.put(new JSONObject()
                            .put("lat", shape.get(i)[0]).put("lon", shape.get(i)[1]));
                }
                double[] last = shape.get(shape.size() - 1);
                points.put(new JSONObject().put("lat", last[0]).put("lon", last[1]));
                String body = new JSONObject()
                        .put("route", new JSONObject().put("points", points)).toString();

                List<Poi> all = new ArrayList<>();
                all.addAll(tomtomAlongRoute(ctx, "stacja paliw", true, body));
                all.addAll(tomtomAlongRoute(ctx, "parking", false, body));
                cb.onPois(all);
            } catch (Exception e) {
                cb.onError("Nie udało się pobrać parkingów i stacji: " + e.getMessage());
            }
        }).start();
    }

    private static List<Poi> tomtomAlongRoute(Context ctx, String query,
                                              boolean fuel, String body) throws Exception {
        String url = "https://api.tomtom.com/search/2/searchAlongRoute/"
                + URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                + ".json?key=" + Prefs.tomtomKey(ctx)
                + "&maxDetourTime=900&limit=20&language=pl-PL&detourOffset=true&spreadingMode=auto";
        JSONObject resp = new JSONObject(httpPost(url, body));
        JSONArray results = resp.optJSONArray("results");
        List<Poi> pois = new ArrayList<>();
        if (results == null) return pois;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.getJSONObject(i);
            JSONObject pos = r.optJSONObject("position");
            if (pos == null) continue;
            Poi poi = new Poi();
            poi.fuel = fuel;
            poi.lat = pos.optDouble("lat");
            poi.lon = pos.optDouble("lon");
            JSONObject poiObj = r.optJSONObject("poi");
            poi.name = poiObj != null ? poiObj.optString("name") : "";
            JSONObject addr = r.optJSONObject("address");
            if (poi.name.isEmpty() && addr != null) {
                poi.name = addr.optString("freeformAddress");
            }
            if (poi.name.isEmpty()) poi.name = fuel ? "Stacja paliw" : "Parking";
            poi.detourSec = r.optInt("detourTime");
            pois.add(poi);
        }
        return pois;
    }

    interface TestCallback { void onResult(boolean ok, String message); }

    /** Verify the saved TomTom key really works (not a masked copy). */
    static void testTomTomKey(Context ctx, TestCallback cb) {
        new Thread(() -> {
            try {
                tomtomSearch(ctx, "Berlin Alexanderplatz");
                cb.onResult(true, "Klucz TomTom działa ✅");
            } catch (Exception e) {
                cb.onResult(false, "TomTom odrzucił klucz: " + e.getMessage());
            }
        }).start();
    }

    // ---------------- TomTom ----------------

    private static List<Place> tomtomSearch(Context ctx, String query) throws Exception {
        return tomtomSearch(ctx, query, 0, 0);
    }

    private static List<Place> tomtomSearch(Context ctx, String query,
                                            double biasLat, double biasLon) throws Exception {
        StringBuilder url = new StringBuilder("https://api.tomtom.com/search/2/search/"
                + URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                + ".json?key=" + Prefs.tomtomKey(ctx)
                + "&countrySet=PL,DE&language=pl-PL&limit=10&typeahead=true");
        if (biasLat != 0 || biasLon != 0) {
            url.append(String.format(java.util.Locale.US, "&lat=%f&lon=%f",
                    biasLat, biasLon));
        }
        JSONObject resp = new JSONObject(httpGet(url.toString()));
        JSONArray results = resp.optJSONArray("results");
        List<Place> places = new ArrayList<>();
        if (results != null) {
            for (int i = 0; i < results.length(); i++) {
                JSONObject r = results.getJSONObject(i);
                JSONObject pos = r.optJSONObject("position");
                if (pos == null) continue;
                String name = "";
                JSONObject poi = r.optJSONObject("poi");
                if (poi != null) name = poi.optString("name");
                JSONObject addr = r.optJSONObject("address");
                String free = addr != null ? addr.optString("freeformAddress") : "";
                String label = name.isEmpty() ? free
                        : (free.isEmpty() ? name : name + ", " + free);
                if (label.isEmpty()) label = query;
                Place place = new Place(label, pos.getDouble("lat"), pos.getDouble("lon"));
                place.isPoi = poi != null && !name.isEmpty();
                if (poi != null) {
                    JSONArray cats = poi.optJSONArray("categories");
                    if (cats != null && cats.length() > 0) {
                        place.category = cats.optString(0);
                    }
                }
                place.distanceM = r.optDouble("dist", -1);
                places.add(place);
            }
        }
        if (places.isEmpty()) throw new Exception("Brak wyników TomTom");
        return places;
    }

    private static Place tomtomReverse(Context ctx, double lat, double lon) throws Exception {
        String url = String.format(java.util.Locale.US,
                "https://api.tomtom.com/search/2/reverseGeocode/%f,%f.json"
                        + "?key=%s&language=pl-PL",
                lat, lon, Prefs.tomtomKey(ctx));
        JSONObject resp = new JSONObject(httpGet(url));
        JSONArray addresses = resp.optJSONArray("addresses");
        if (addresses != null && addresses.length() > 0) {
            JSONObject addr = addresses.getJSONObject(0).optJSONObject("address");
            if (addr != null) {
                String free = addr.optString("freeformAddress");
                if (!free.isEmpty()) return new Place(free, lat, lon);
            }
        }
        throw new Exception("Brak adresu TomTom");
    }

    private static List<Route> tomtomRoutes(Context ctx, double fromLat, double fromLon,
                                     double toLat, double toLon) throws Exception {
        StringBuilder url = new StringBuilder(String.format(java.util.Locale.US,
                "https://api.tomtom.com/routing/1/calculateRoute/%f,%f:%f,%f/json"
                        + "?key=%s&travelMode=truck&vehicleCommercial=true"
                        + "&vehicleLength=%f&vehicleWidth=%f&vehicleHeight=%f"
                        + "&vehicleWeight=%d&vehicleAxleWeight=%d&vehicleMaxSpeed=%d"
                        + "&traffic=true&routeType=fastest&maxAlternatives=2&alternativeType=anyRoute"
                        + "&instructionsType=text&language=pl-PL"
                        + "&sectionType=traffic&sectionType=speedLimit&computeTravelTimeFor=all",
                fromLat, fromLon, toLat, toLon, Prefs.tomtomKey(ctx),
                Prefs.length(ctx), Prefs.width(ctx), Prefs.height(ctx),
                Math.round(Prefs.weight(ctx) * 1000),
                Math.round(Prefs.axleLoad(ctx) * 1000),
                Prefs.maxSpeed(ctx)));
        if (Prefs.avoidTolls(ctx)) url.append("&avoid=tollRoads");
        if (Prefs.hazmat(ctx)) url.append("&vehicleLoadType=USHazmatClass3");

        JSONObject resp = new JSONObject(httpGet(url.toString()));
        JSONArray routes = resp.optJSONArray("routes");
        if (routes == null || routes.length() == 0) {
            throw new Exception("TomTom nie zwrócił trasy");
        }
        List<Route> parsed = new ArrayList<>();
        for (int ri = 0; ri < routes.length(); ri++) {
            parsed.add(parseTomtomRoute(routes.getJSONObject(ri)));
        }
        return distinctRoutes(parsed);
    }

    private static Route parseTomtomRoute(JSONObject r) throws Exception {
        JSONObject summary = r.getJSONObject("summary");
        Route route = new Route();
        route.provider = "TomTom";
        route.lengthKm = summary.optDouble("lengthInMeters") / 1000.0;
        route.timeSec = summary.optDouble("travelTimeInSeconds");
        route.trafficDelaySec = summary.optDouble("trafficDelayInSeconds");

        JSONArray legs = r.optJSONArray("legs");
        if (legs != null) {
            for (int i = 0; i < legs.length(); i++) {
                JSONArray points = legs.getJSONObject(i).optJSONArray("points");
                if (points == null) continue;
                for (int j = 0; j < points.length(); j++) {
                    JSONObject pt = points.getJSONObject(j);
                    route.shape.add(new double[]{
                            pt.getDouble("latitude"), pt.getDouble("longitude")});
                }
            }
        }
        if (route.shape.isEmpty()) throw new Exception("TomTom: pusta geometria trasy");

        JSONArray sections = r.optJSONArray("sections");
        if (sections != null) {
            for (int i = 0; i < sections.length(); i++) {
                JSONObject sec = sections.getJSONObject(i);
                if ("TRAFFIC".equals(sec.optString("sectionType"))) {
                    int magnitude = sec.optInt("magnitudeOfDelay", 0);
                    String category = sec.optString("simpleCategory", "");
                    boolean closed = category.contains("CLOSURE");
                    int level = closed ? 5
                            : magnitude == 1 ? 1
                            : magnitude == 2 ? 2
                            : magnitude == 3 ? 3
                            : magnitude >= 4 ? 4 : 0;
                    if (level > 0) {
                        route.trafficSections.add(new int[]{
                                sec.optInt("startPointIndex"),
                                sec.optInt("endPointIndex"),
                                level,
                                sec.optInt("delayInSeconds", 0)});
                    }
                }
                if ("SPEED_LIMIT".equals(sec.optString("sectionType"))) {
                    int limit = sec.optInt("maxSpeedLimitInKmh");
                    if (limit > 0) {
                        route.speedLimits.add(new int[]{
                                sec.optInt("startPointIndex"),
                                sec.optInt("endPointIndex"), limit});
                    }
                }
            }
        }

        JSONObject guidance = r.optJSONObject("guidance");
        JSONArray instructions = guidance != null
                ? guidance.optJSONArray("instructions") : null;
        if (instructions != null) {
            for (int i = 0; i < instructions.length(); i++) {
                JSONObject ins = instructions.getJSONObject(i);
                Maneuver man = new Maneuver();
                man.instruction = ins.optString("message");
                man.verbal = man.instruction;
                man.type = tomtomManeuverType(ins.optString("maneuver"));
                man.beginIndex = Math.min(ins.optInt("pointIndex"),
                        route.shape.size() - 1);
                route.maneuvers.add(man);
            }
        }
        return route;
    }

    /** Map TomTom maneuver codes onto the arrow types used by the UI. */
    private static int tomtomManeuverType(String maneuver) {
        if (maneuver == null) return 1;
        String m = maneuver.toUpperCase(java.util.Locale.US);
        if (m.contains("ARRIVE") || m.contains("DESTINATION")) return 4;
        if (m.contains("ROUNDABOUT")) return 26;
        if (m.contains("UTURN") || m.contains("U_TURN")) return 15;
        if (m.contains("LEFT")) return 11;
        if (m.contains("RIGHT")) return 12;
        return 1; // straight / depart / keep
    }

    /** Valhalla shapes are encoded polylines with 6 decimal places. */
    static List<double[]> decodePolyline6(String encoded) {
        List<double[]> points = new ArrayList<>();
        int index = 0, lat = 0, lon = 0;
        while (index < encoded.length()) {
            int[] dLat = decodeValue(encoded, index);
            lat += dLat[0]; index = dLat[1];
            int[] dLon = decodeValue(encoded, index);
            lon += dLon[0]; index = dLon[1];
            points.add(new double[]{lat / 1e6, lon / 1e6});
        }
        return points;
    }

    private static int[] decodeValue(String s, int index) {
        int result = 0, shift = 0, b;
        do {
            b = s.charAt(index++) - 63;
            result |= (b & 0x1f) << shift;
            shift += 5;
        } while (b >= 0x20);
        int value = (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
        return new int[]{value, index};
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestProperty("User-Agent", UA);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        return read(conn);
    }

    private static String httpPost(String url, String json) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return read(conn);
    }

    private static String read(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        BufferedReader reader = new BufferedReader(new InputStreamReader(
                code >= 400 ? conn.getErrorStream() : conn.getInputStream(),
                StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        if (code >= 400) throw new Exception("HTTP " + code + ": " + sb);
        return sb.toString();
    }
}
