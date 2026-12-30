# Nawigacja TIR

Prototyp nawigacji ciężarowej w ciemnym motywie (inspirowany TomTom GO
Professional), z alertami fotoradarów z aplikacji CamSam.

## Wersja 0.1

- Profil pojazdu (domyślnie: 16,5 m długości, 2,55 m szerokości, 4,0 m
  wysokości, 40 t, bez ADR) — edytowalny w aplikacji.
- Trasy dla ciężarówek: silnik Valhalla na danych OpenStreetMap,
  z ograniczeniami wysokości/szerokości/długości/masy/nacisku osi/ADR
  tam, gdzie są oznaczone w OSM. Instrukcje głosowe po polsku.
- Wyszukiwanie adresów w Polsce i Niemczech (Nominatim).
- Mapa ciemna (CARTO/OpenStreetMap), pozycja GPS, prędkość, ETA,
  pozostały dystans, baner następnego manewru, przeliczanie po zjeździe
  z trasy, lista manewrów.
- Alerty CamSam/CamSam PLUS: aplikacja nasłuchuje powiadomień CamSam
  (wymaga zgody „Dostęp do powiadomień”) i pokazuje je jako duży baner
  na mapie z komunikatem głosowym i wibracją. W tle wysyła własne
  powiadomienie o wysokim priorytecie.

## Ograniczenia prototypu

- Wymaga internetu (mapa, wyszukiwanie, wyznaczanie trasy). Mapy offline
  PL/DE to kolejny etap.
- Brak ruchu drogowego na żywo (jak TomTom Traffic) i prowadzenia pasami.
- Dane ograniczeń w OpenStreetMap bywają niepełne — znaki drogowe zawsze
  mają pierwszeństwo przed nawigacją. Nie polegaj wyłącznie na aplikacji.

## Instalacja

APK jest podpisany własnym kluczem i prosi o dostęp do powiadomień,
więc Google Play Protect zablokuje instalację z pliku. Wyłącz chwilowo
„Skanuj aplikacje za pomocą Play Protect” (Sklep Play → profil →
Play Protect → ustawienia), zainstaluj aplikację i włącz skanowanie
z powrotem. Potem w aplikacji: przycisk CamSam → Włącz dostęp →
zezwól aplikacji Nawigacja TIR.

## Budowanie

JDK 17 + Android SDK (platforms;android-35, build-tools;35.0.0):

```bash
./build.sh
```

Czysta Java, bez bibliotek zewnętrznych (minSdk 26, targetSdk 35).
Mapa w WebView (Leaflet + kafelki CARTO/OSM).
