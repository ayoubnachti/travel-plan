#!/usr/bin/env bash
# Adds 45 upcoming demo travels (Morocco and abroad) through the public API, on top of
# scripts/demo-data.sh. Run demo-data.sh first: the travels are shared between its two managers.
#
# Safe to re-run: a travel whose title already exists is skipped. Dates are counted from today.
# No Fes or Chefchaouen trip here, and the Essaouira ones start late: demo-data.sh checks the first
# suggestion of travelers one and four, and such a trip could take its place.
#
# Needs bash, curl, jq and GNU date. Env: USER_ADMIN_PASSWORD, API_BASE (default: dev gateway).
set -Eeuo pipefail

API_BASE="${API_BASE:-http://127.0.0.1:8080}"
API_BASE="${API_BASE%/}"
: "${USER_ADMIN_PASSWORD:?Export USER_ADMIN_PASSWORD first}"
for tool in curl jq; do
  command -v "$tool" >/dev/null || { echo "ERROR: $tool is required." >&2; exit 1; }
done

jq() { command jq "$@" | tr -d '\r'; }   # jq on Windows writes CRLF

HTTP_STATUS="" HTTP_BODY=""
request() {   # method path token [json body]
  local response
  local -a args=(-sS -X "$1" "${API_BASE}$2")
  [[ -n "$3" ]] && args+=(-H "Authorization: Bearer $3")
  [[ -n "${4:-}" ]] && args+=(-H "Content-Type: application/json" --data-binary @-)
  response="$(printf '%s' "${4:-}" | curl "${args[@]}" -w $'\n%{http_code}')" \
    || { echo "ERROR: request failed: $1 $2" >&2; exit 1; }
  HTTP_STATUS="${response##*$'\n'}"
  HTTP_BODY="${response%$'\n'*}"
}
expect() {    # status description
  [[ "$HTTP_STATUS" == "$1" ]] && return
  echo "ERROR: $2: HTTP $HTTP_STATUS (expected $1)" >&2
  echo "$HTTP_BODY" >&2
  exit 1
}

# title | destinations | starts in (days) | length (days) | places | price EUR | activities | accommodation | transport | description
# Lists use ";", and "Type: name" inside them.
travels() {
  cat <<'DATA'
Toubkal Summit Trek|Imlil, Morocco|45|4|10|420|Hiking: Toubkal summit climb;Hiking: Mizane valley walk|Lodge: Toubkal base refuge|Minibus: Marrakech transfer|Climb the highest peak in North Africa with a local mountain guide and two nights in a refuge.
Berber Villages Walk|Imlil, Morocco|120|3|12|260|Walking: Village to village walk;Food: Tagine cooking with a family|Guesthouse: Azzaden valley house|Minibus: Marrakech transfer|An easy walk between High Atlas villages, with home cooking and mountain views every day.
Erg Chebbi Camel Trek|Merzouga, Morocco|38|3|14|340|Adventure: Sunset camel ride;Culture: Gnawa music evening|Camp: Luxury desert camp|4x4: Dune transfer|Ride into the dunes at sunset, sleep under the stars and wake up for sunrise over Erg Chebbi.
Desert Stars Weekend|Merzouga, Morocco|95|2|16|230|Nature: Stargazing with a guide|Camp: Starlight tent camp|4x4: Dune transfer|A short escape for the clearest night sky in Morocco, with a telescope and an astronomer guide.
Essaouira Kitesurf Week|Essaouira, Morocco|130|6|8|690|Water sports: Kitesurf lessons;Walking: Ramparts and port walk|Hotel: Medina sea hotel|Bus: Marrakech coach|Five days of lessons for beginners and improvers in the windiest bay on the Atlantic coast.
Essaouira Food and Music|Essaouira, Morocco|165|3|12|310|Food: Port fish market lunch;Culture: Gnawa workshop|Riad: Blue shutters riad|Bus: Marrakech coach|Grilled sardines at the port, a hands-on Gnawa session and slow evenings in the white medina.
Marrakech City Break|Marrakech, Morocco|14|3|20|280|Culture: Souks and palaces tour;Food: Jemaa el-Fna food walk|Riad: Orange courtyard riad|Van: Airport transfer|Palaces, gardens and souks by day, then the food stalls of Jemaa el-Fna by night.
Marrakech and Ourika Valley|Marrakech, Morocco;Ourika, Morocco|52|4|15|360|Hiking: Setti Fatma waterfalls;Culture: Souks and palaces tour|Riad: Orange courtyard riad|Minibus: Valley transfer|Two days in the red city, then a green valley with waterfalls an hour away.
Rabat and Casablanca Heritage|Rabat, Morocco;Casablanca, Morocco|28|3|18|290|Culture: Hassan II Mosque visit;Culture: Kasbah of the Udayas walk|Hotel: Atlantic city hotel|Train: Al Boraq and city trains|The capital and the economic heart of Morocco, linked by train along the ocean.
Tangier and Cap Spartel|Tangier, Morocco|35|3|16|270|Culture: Kasbah museum tour;Nature: Hercules caves visit|Hotel: Bay view hotel|Train: Al Boraq high-speed train|Where the Atlantic meets the Mediterranean: old cafes, sea caves and views of Spain.
Ouarzazate Film Studios|Ouarzazate, Morocco;Ait Ben Haddou, Morocco|60|3|18|320|Culture: Film studios tour;Culture: Ait Ben Haddou ksar visit|Hotel: Kasbah hotel|Bus: Tizi n Tichka coach|Walk through famous film sets and the earthen ksar that has starred in dozens of movies.
Dades and Todra Gorges|Tinghir, Morocco|74|4|12|410|Hiking: Todra gorge hike;Climbing: First climbing lesson|Guesthouse: Gorge guesthouse|4x4: Valley road transfer|Two spectacular canyons, palm groves and a first taste of rock climbing.
Agadir Beach Holiday|Agadir, Morocco|88|7|24|560|Beach: Free beach days;Water sports: Surf taster session|Resort: Seafront resort|Van: Airport transfer|A relaxed week by the sea with ten kilometres of sand and a surf lesson included.
Taghazout Surf Camp|Taghazout, Morocco|102|6|12|480|Water sports: Daily surf coaching;Wellness: Morning yoga|Camp: Surf house|Van: Airport transfer|Daily coaching on friendly waves, yoga at sunrise and dinners on the terrace.
Paradise Valley Swim and Hike|Agadir, Morocco|142|2|14|150|Hiking: Paradise Valley pools hike|Guesthouse: Palm valley house|Minibus: Valley transfer|Natural pools between palm trees and a quiet night in the mountains behind Agadir.
Dakhla Lagoon Escape|Dakhla, Morocco|156|5|10|790|Water sports: Lagoon kitesurf session;Nature: White dune boat trip|Lodge: Lagoon eco-lodge|Plane: Domestic flight|Turquoise water, white dunes and oysters in the far south of Morocco.
Ifrane and the Cedar Forest|Ifrane, Morocco;Azrou, Morocco|20|2|16|190|Nature: Cedar forest and monkeys walk;Winter: Snow day at Michlifen|Hotel: Alpine style hotel|Bus: Mountain coach|Snow, cedar trees and Barbary macaques in the town they call the Switzerland of Morocco.
Meknes and Volubilis|Meknes, Morocco;Volubilis, Morocco|67|2|20|210|Culture: Roman ruins visit;Culture: Bab Mansour tour|Riad: Imperial riad|Bus: Group coach|An imperial city and the best preserved Roman ruins in the country.
Oujda and Saidia Coast|Oujda, Morocco;Saidia, Morocco|178|4|20|330|Beach: Saidia beach days;Food: Karane street food walk|Resort: Marina resort|Train: Oujda night train|The capital of the east, its street food, and the long golden beach of Saidia.
Al Hoceima National Park|Al Hoceima, Morocco|190|4|12|370|Hiking: Cliff path hike;Water sports: Sea kayak to hidden coves|Guesthouse: Rif village house|Minibus: Coast transfer|Cliffs, coves and clear Mediterranean water in one of the wildest parks in Morocco.
Andalusia Grand Tour|Seville, Spain;Cordoba, Spain;Granada, Spain|78|7|20|980|Culture: Alhambra guided visit;Culture: Mezquita visit;Food: Tapas evening|Hotel: Old town hotels|Train: High-speed rail|Three cities, one shared history: the Alcazar, the Mezquita and the Alhambra.
Barcelona Gaudi Weekend|Barcelona, Spain|42|3|18|520|Culture: Sagrada Familia visit;Food: Tapas evening|Hotel: Eixample hotel|Plane: Return flight|The best of Gaudi in three days, with a tapas night in the Gothic quarter.
Lisbon and Sintra|Lisbon, Portugal;Sintra, Portugal|56|4|16|610|Culture: Pena Palace visit;Food: Pastel de nata workshop|Hotel: Alfama hotel|Plane: Return flight|Tiled streets, yellow trams and the fairy-tale palaces of Sintra.
Porto and Douro Valley|Porto, Portugal|110|4|14|640|Nature: Douro river cruise;Culture: Ribeira old town walk|Guesthouse: Riverside guesthouse|Plane: Return flight|Terraced hills, a slow river cruise and sunset over the Ribeira.
Paris Classics|Paris, France|63|4|22|750|Culture: Louvre highlights tour;Culture: Seine evening cruise|Hotel: Left Bank hotel|Plane: Return flight|The Louvre, Montmartre and the Seine at night, with time left for your own discoveries.
Chamonix Ski Week|Chamonix, France|33|6|12|1290|Winter: Ski pass and lessons;Nature: Aiguille du Midi cable car|Chalet: Mont Blanc chalet|Plane: Flight and shuttle|Six days at the foot of Mont Blanc, with lessons for every level.
Rome and the Vatican|Rome, Italy|70|4|20|720|Culture: Colosseum and Forum tour;Food: Fresh pasta class|Hotel: Trastevere hotel|Plane: Return flight|Ancient Rome by day, Trastevere by night, and the pasta you made yourself.
Venice and the Dolomites|Venice, Italy;Cortina, Italy|205|6|12|1150|Hiking: Tre Cime loop;Culture: Grand Canal boat tour|Hotel: Canal and mountain hotels|Train: Regional train|From canals to limestone peaks in less than three hours.
Amalfi Coast Drive|Positano, Italy;Amalfi, Italy|170|5|10|1090|Nature: Path of the Gods walk;Food: Lemon farm lunch|Hotel: Cliffside hotel|Boat: Coastal ferry|Pastel villages, lemon terraces and one of the finest coastal walks in Europe.
Athens and Santorini|Athens, Greece;Santorini, Greece|150|7|16|1240|Culture: Acropolis guided visit;Nature: Caldera sailing trip|Hotel: Caldera view hotel|Boat: Aegean ferry|Classical Athens, then white villages above a volcanic bay.
Istanbul Between Two Continents|Istanbul, Turkey|48|5|20|690|Culture: Hagia Sophia and Topkapi tour;Nature: Bosphorus cruise|Hotel: Sultanahmet hotel|Plane: Return flight|Bazaars, mosques and ferries in the only city that sits on two continents.
Cappadocia Balloon Trip|Goreme, Turkey|115|4|12|870|Adventure: Hot air balloon flight;Hiking: Rose Valley hike|Cave hotel: Fairy chimney cave hotel|Plane: Flight and shuttle|Float over the fairy chimneys at sunrise and sleep in a room carved into the rock.
Cairo and Luxor|Cairo, Egypt;Luxor, Egypt|84|7|18|1050|Culture: Pyramids of Giza visit;Culture: Valley of the Kings tour|Hotel: Nile view hotel|Train: Nile sleeper train|Five thousand years of history, from the pyramids to the royal tombs.
Petra and Wadi Rum|Petra, Jordan;Wadi Rum, Jordan|98|6|14|1180|Culture: Petra by candlelight;Adventure: Wadi Rum jeep tour|Camp: Red sand desert camp|4x4: Desert jeep|The rose city and a night in the red desert that stands in for Mars in films.
Tunis, Carthage and Sidi Bou Said|Tunis, Tunisia|126|4|18|450|Culture: Carthage ruins visit;Culture: Bardo mosaics tour|Hotel: Blue door hotel|Plane: Return flight|Roman mosaics, Punic ports and a blue and white village above the sea.
Dakar and Goree Island|Dakar, Senegal|138|5|14|780|Culture: Goree Island visit;Nature: Pink lake trip|Hotel: Corniche hotel|Plane: Return flight|Music, markets and memory in the westernmost city of Africa.
Kenya Safari|Maasai Mara, Kenya;Nairobi, Kenya|215|8|10|2450|Wildlife: Big five game drives;Culture: Maasai village visit|Lodge: Savannah lodge|4x4: Safari vehicle|Seven days of game drives during the great migration, with expert local guides.
Cape Town and Garden Route|Cape Town, South Africa|260|9|12|1980|Hiking: Table Mountain hike;Wildlife: Penguin beach visit|Guesthouse: Garden Route guesthouses|Minibus: Coastal road trip|Mountains, vineyards and penguins along one of the great road trips of the world.
Zanzibar Spice and Sea|Zanzibar, Tanzania|230|7|16|1450|Beach: Nungwi beach days;Culture: Spice farm tour|Resort: Palm beach resort|Plane: Return flight|Clove plantations, Stone Town alleys and warm turquoise water.
London Museums Weekend|London, United Kingdom|24|3|20|590|Culture: British Museum tour;Culture: West End show|Hotel: South Bank hotel|Plane: Return flight|Great free museums, a show in the West End and a walk along the Thames.
Amsterdam by Bike|Amsterdam, Netherlands|105|3|16|540|Cycling: Canals and windmills ride;Culture: Rijksmuseum visit|Hotel: Canal house hotel|Plane: Return flight|See the city as locals do, then ride out to the windmills and tulip fields.
Iceland Northern Lights|Reykjavik, Iceland|40|5|12|1690|Nature: Northern lights hunt;Nature: Golden Circle tour|Hotel: Harbour hotel|Minibus: Ring road minibus|Geysers, waterfalls, hot springs and the best chance to see the aurora.
Norwegian Fjords|Bergen, Norway|185|6|14|1580|Nature: Naeroyfjord cruise;Hiking: Trolltunga hike|Hotel: Wooden wharf hotel|Train: Flam railway|Deep blue fjords, a famous mountain railway and a cliff you will never forget.
Kyoto and Tokyo in Blossom|Tokyo, Japan;Kyoto, Japan|82|10|14|2890|Culture: Fushimi Inari walk;Food: Sushi workshop;Nature: Cherry blossom picnic|Ryokan: Traditional ryokan|Train: Shinkansen|Ten days between neon streets and quiet temples, timed for the cherry blossom.
Bali Wellness Retreat|Ubud, Indonesia|245|8|12|1390|Wellness: Daily yoga and massage;Nature: Rice terraces walk|Villa: Jungle villa|Plane: Return flight|Slow down with yoga, rice terraces and temple visits in the green heart of Bali.
DATA
}

echo "Logging in as admin on $API_BASE ..."
body="$(USER_ADMIN_PASSWORD="$USER_ADMIN_PASSWORD" command jq -n '{username: "admin", password: env.USER_ADMIN_PASSWORD}')"
request POST /api/auth/login "" "$body"
expect 200 "Admin login"
TOKEN="$(jq -er '.accessToken' <<<"$HTTP_BODY")"

request GET "/api/users?role=TRAVEL_MANAGER&page=0&size=100" "$TOKEN"
expect 200 "List managers"
MANAGERS=()
for name in demo.manager.one demo.manager.two; do
  id="$(jq -r --arg n "$name" '.content[] | select(.username == $n) | .id' <<<"$HTTP_BODY")"
  [[ -n "$id" ]] || { echo "ERROR: $name not found. Run scripts/demo-data.sh first." >&2; exit 1; }
  MANAGERS+=("$id")
done

request GET /api/travels "$TOKEN"
expect 200 "List travels"
EXISTING="$(jq -r '.[].title' <<<"$HTTP_BODY")"

today="$(date -u +%F)"
created=0 skipped=0 n=0
# File descriptor 3, so that nothing in the loop can read the list by accident.
while IFS='|' read -r -u 3 title places start days capacity price activities stay transport text; do
  manager="${MANAGERS[n % 2]}"
  n=$((n + 1))
  if grep -qxF -- "$title" <<<"$EXISTING"; then
    echo "EXISTS:  $title"
    skipped=$((skipped + 1))
    continue
  fi
  first="$(date -u -d "$today + $start days" +%F)"
  last="$(date -u -d "$today + $((start + days - 1)) days" +%F)"
  payload="$(jq -n --arg title "$title" --arg text "$text" --arg first "$first" --arg last "$last" \
    --argjson capacity "$capacity" --argjson price "$price" --arg manager "$manager" \
    --arg places "$places" --arg activities "$activities" --arg stay "$stay" --arg transport "$transport" '
    def typed: split(";") | map(split(": ") | {type: .[0], name: (.[1:] | join(": "))});
    {title: $title, description: $text, startDate: $first, endDate: $last,
     capacity: $capacity, price: $price, managerId: $manager,
     destinations: ($places | split(";") | map({name: .})),
     activities: ($activities | typed), accommodations: ($stay | typed), transports: ($transport | typed)}')"
  request POST /api/travels "$TOKEN" "$payload"
  expect 201 "Create $title"
  echo "CREATED: $title ($first, EUR $price)"
  created=$((created + 1))
done 3< <(travels)

request GET "/api/travels/upcoming?page=0&size=1" "$TOKEN"
expect 200 "Count upcoming travels"
echo
echo "Done: $created created, $skipped already there. Upcoming travels now: $(jq -r '.totalElements' <<<"$HTTP_BODY")."
