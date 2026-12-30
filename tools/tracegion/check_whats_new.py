"""Asks TMDB what the What's New page asks it, and prints each service's number, name, logo and how much is new.
Needs TMDB_API_KEY. Never prints the key or an address, and never fails a build."""
import datetime, json, os, pathlib, re, urllib.parse, urllib.request

KEY = os.environ.get("TMDB_API_KEY", "")
SRC = pathlib.Path(__file__).parents[2] / "app/src/main/java/com/nuvio/tv/core/whatsnew/StreamingService.kt"


def ask(path, **q):
    q["api_key"] = KEY
    try:
        with urllib.request.urlopen("https://api.themoviedb.org/3/" + path + "?" + urllib.parse.urlencode(q), timeout=20) as r:
            return json.load(r)
    except Exception as e:
        print("  no answer:", type(e).__name__, getattr(e, "code", ""))
        return {}


def main():
    if not KEY:
        return print("No TMDB key.")
    lists = {t: {p["provider_id"]: p for p in ask("watch/providers/" + t, watch_region="US").get("results", [])} for t in ("tv", "movie")}
    print("listed:", len(lists["tv"]), "for shows,", len(lists["movie"]), "for films")
    today = datetime.date.today()
    since = str(today - datetime.timedelta(days=30))
    for label, ids, names in re.findall(r'^    [A-Z_]+\("([^"]+)", setOf\(([\d, ]+)\)(.*?)\)[,;]', SRC.read_text(), re.M):
        known = [int(i) for i in ids.split(",")]
        names = re.findall(r'"([^"]+)"', names)

        def ours(listed):
            named = [i for i, p in listed.items() if "channel" not in p["provider_name"].lower()
                     and any(p["provider_name"].strip().lower() == n or p["provider_name"].strip().lower().startswith(n + " ") for n in names)]
            return [i for i in known if i in listed] + [i for i in named if i not in known]

        both = {**lists["movie"], **lists["tv"]}
        found = ours(both)
        logo = next((both[i] for i in found if both[i].get("logo_path")), None)
        got = False
        if logo:
            try:
                got = len(urllib.request.urlopen("https://image.tmdb.org/t/p/w300" + logo["logo_path"], timeout=20).read())
            except Exception as e:
                got = type(e).__name__
        common = dict(sort_by="popularity.desc", watch_region="US", with_watch_monetization_types="flatrate|free|ads")
        shows = ask("discover/tv", with_watch_providers="|".join(map(str, ours(lists["tv"]) or known)), **{"air_date.gte": since, "air_date.lte": str(today)}, **common)
        films = ask("discover/movie", with_watch_providers="|".join(map(str, ours(lists["movie"]) or known)), region="US", with_release_type="4|6",
                    **{"release_date.gte": since, "release_date.lte": str(today), "primary_release_date.gte": str(today - datetime.timedelta(days=365))}, **common)
        print(f"{label}: {[(i, both[i]['provider_name']) for i in found]} logo from {logo and logo['provider_name']!r}, {got} bytes;"
              f" films {films.get('total_results')}, shows on air {shows.get('total_results')}")
        for r in films.get('results', []):
            print('   ', r.get('release_date'), r.get('title'), '' if r.get('backdrop_path') or r.get('poster_path') else '(no picture)')


main()
