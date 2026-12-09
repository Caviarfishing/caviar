"""Caviar Weather – preia datele AFDJ (cote + prognoză), ANM (observații) și avizele AFDJ.
Rulează în GitHub Actions la 30 de minute și scrie data/afdj.json, data/anm.json, data/rss.json."""
import json, math, os, re, sys, html, urllib.request
from email.utils import parsedate_to_datetime
import xml.etree.ElementTree as ET

OUT = sys.argv[1] if len(sys.argv) > 1 else "data"
LIVE = "https://caviarfishing.github.io/caviar/data/"
UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
os.makedirs(OUT, exist_ok=True)

def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "ro-RO,ro;q=0.9"})
    with urllib.request.urlopen(req, timeout=40) as r:
        return r.read().decode("utf-8", "replace")

def num(s):
    if s is None: return None
    m = re.search(r"[-+]?\d+(?:[.,]\d+)?", str(s))
    return float(m.group(0).replace(",", ".").replace("+", "")) if m else None

def ri(v): return None if v is None else int(round(v))
def strip(h): return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", h))).strip()
HOURS = [24, 48, 72, 96, 120, 144, 168]

def afdj():
    rows = []
    try:
        page = get("https://afdj.ro/ro/cotele-dunarii")
        for tr in re.split(r"<tr[\s>]", page, flags=re.I)[1:]:
            tr = tr.split("</tr>")[0]
            c = {re.sub(r"^field-", "", m.group(1)): strip(m.group(2)) for m in
                 re.finditer(r'<td[^>]*?class="[^"]*?views-field-([a-z0-9-]+)[^"]*"[^>]*>(.*?)</td>', tr, re.S | re.I)}
            if not c.get("localitatea"): continue
            rows.append({"station": c["localitatea"], "cota": ri(num(c.get("cota"))), "variatie": ri(num(c.get("variatia"))),
                         "temp": num(c.get("temperatura-masurata")),
                         "date": c.get("field-data-actualiz-cote") or c.get("data-actualiz-cote"),
                         "forecast": [ri(num(c.get(f"tendinta-{h}h"))) for h in HOURS]})
    except Exception as e:
        print("AFDJ HTML:", e)
    if not rows:
      try:
        x = ET.fromstring(get("https://afdj.ro/ro/tabel_cotele_dunarii/xml"))
        for it in x.findall("item"):
            g = lambda f: (it.findtext(f + "/value") or it.findtext(f) or "").strip() or None
            name = g("field_localitatea") or g("title")
            if not name: continue
            rows.append({"station": name, "cota": ri(num(g("field_cota"))), "variatie": ri(num(g("field_variatia"))),
                         "temp": num(g("field_temperatura_masurata")), "date": (g("field_field_data_actualiz_cote") or "")[:10],
                         "forecast": [ri(num(g(f"field_tendinta_{h}h"))) for h in HOURS]})
      except Exception as e:
        print("AFDJ XML:", e)
    if not rows:
        try:
            rows = json.loads(get("https://home-maintenance.ro/wp-json/caviar/v1/afdj")).get("afdj") or []
        except Exception as e:
            print("AFDJ releu:", e)
    if not rows: raise RuntimeError("AFDJ gol")
    return rows

def anm():
    d = json.loads(get("https://www.meteoromania.ro/wp-json/meteoapi/v2/starea-vremii"))
    out = []
    for f in d.get("features", []):
        p = f.get("properties", {}); c = (f.get("geometry") or {}).get("coordinates")
        if not c: continue
        x, y = float(c[0]), float(c[1])
        lon = math.degrees(x / 6378137.0); lat = math.degrees(2 * math.atan(math.exp(y / 6378137.0)) - math.pi / 2)
        pres = str(p.get("presiunetext") or ""); vant = str(p.get("vant") or "")
        m = re.search(r"directia\s*:\s*([A-Za-z]+)", vant)
        w = num(vant); sky = str(p.get("nebulozitate") or "")
        out.append({"name": str(p.get("nume", "")).title(), "lat": round(lat, 4), "lon": round(lon, 4),
                    "temp": num(p.get("tempe")), "pressure": num(pres),
                    "trend": pres.split(",", 1)[1].strip() if "," in pres else None,
                    "wind": None if w is None else round(w * 3.6, 1), "dirTxt": m.group(1) if m else None,
                    "sky": sky if sky and sky != "indisponibil" else None, "water": num(p.get("tempapa")),
                    "time": str(p.get("actualizat") or "").replace("&nbsp;", " ")})
    if not out: raise RuntimeError("ANM gol")
    return out

def rss():
    x = ET.fromstring(get("https://www.afdj.ro/ro/rss/harti"))
    out = []
    for it in x.iter("item"):
        t = None
        try: t = int(parsedate_to_datetime(it.findtext("pubDate")).timestamp() * 1000)
        except Exception: pass
        out.append({"title": (it.findtext("title") or "").strip(), "text": strip(it.findtext("description") or ""), "time": t})
    return out

for name, fn in (("afdj", afdj), ("anm", anm), ("rss", rss)):
    try:
        data = fn(); print(name, "OK", len(data))
    except Exception as e:
        print(name, "EROARE", e, "– păstrez ultima versiune publicată")
        try: data = json.loads(get(LIVE + name + ".json"))
        except Exception: data = []
    with open(os.path.join(OUT, name + ".json"), "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False)


# Date reduse pentru ceasul Garmin (Cota Dunarii): Tulcea primul, fara diacritice
import unicodedata
def ascii_(t): return unicodedata.normalize("NFKD", str(t or "")).encode("ascii", "ignore").decode()
try:
    rows = json.load(open(os.path.join(OUT, "afdj.json"), encoding="utf-8"))
    rows = sorted(rows, key=lambda r: 0 if "tulcea" in str(r.get("station", "")).lower() else 1)
    g = {"t": next((r.get("date") for r in rows if r.get("date")), ""),
         "s": [{"n": ascii_(r.get("station")), "c": r.get("cota"), "v": r.get("variatie"),
                "w": None if r.get("temp") is None else int(round(r["temp"])),
                "f": (r.get("forecast") or [])[:5]} for r in rows if r.get("cota") is not None]}
    try:
        import datetime as _dt
        d0 = _dt.datetime.strptime(g["t"][:10], "%d/%m/%Y")
        g["z"] = [(d0 + _dt.timedelta(days=k)).strftime("%d.%m") for k in range(1, 6)]
        g["zw"] = [["Lu", "Ma", "Mi", "Jo", "Vi", "Sa", "Du"][(d0 + _dt.timedelta(days=k)).weekday()] for k in range(1, 6)]
    except Exception:
        g["z"] = ["+%d" % k for k in range(1, 6)]
    # minim/maxim istoric per statie (pentru inelul de pe ceas), pastrat din versiunea publicata anterior
    try:
        prev = json.loads(get("https://caviarfishing.github.io/caviar/data/garmin.json"))
        pr = {x.get("n"): x.get("r") for x in prev.get("s", []) if x.get("r")}
    except Exception:
        pr = {}
    # cote istorice (cm): maxime din viiturile 2006/2010, minime din secetele 2003/2026
    # (Prefectura Tulcea, ANAR, AFDJ); se extind automat daca apar valori noi
    HIST = {"Sulina": (10, 155), "Tulcea": (-10, 439), "Isaccea": (5, 538), "Galati": (5, 677), "Braila": (-10, 709),
            "Harsova": (-80, 729), "Cernavoda": (-110, 685), "Calarasi": (-135, 683), "Oltenita": (-140, 700),
            "Giurgiu": (-145, 720), "Zimnicea": (-120, 720), "Turnu Magurele": (-110, 691), "Corabia": (-110, 665),
            "Bechet": (-110, 735), "Calafat": (-120, 750)}
    for x in g["s"]:
        vals = [v for v in [x.get("c")] + list(x.get("f") or []) if isinstance(v, (int, float))]
        old_r = pr.get(x["n"]) or ([min(vals), max(vals)] if vals else None)
        if old_r and vals:
            lo, hi = int(min([old_r[0]] + vals)), int(max([old_r[1]] + vals))
            h = HIST.get(x["n"])
            if h: lo, hi = min(lo, h[0]), max(hi, h[1])
            x["r"] = [lo, hi]
    # vremea (yr.no / MET Norway) pentru fiecare statie: acum + min/max pe 5 zile
    COORD = {"Tulcea": (45.18, 28.80), "Sulina": (45.16, 29.65), "Isaccea": (45.27, 28.46), "Galati": (45.43, 28.05),
             "Braila": (45.27, 27.96), "Harsova": (44.68, 27.95), "Cernavoda": (44.34, 28.03), "Calarasi": (44.20, 27.33),
             "Oltenita": (44.08, 26.64), "Giurgiu": (43.90, 25.97), "Zimnicea": (43.65, 25.37), "Turnu Magurele": (43.75, 24.87),
             "Corabia": (43.77, 24.50), "Bechet": (43.78, 23.96), "Rast": (43.89, 23.29), "Calafat": (43.99, 22.93),
             "Cetate": (44.10, 23.05), "Gruia": (44.27, 22.71), "Drobeta Turnu Severin": (44.63, 22.66), "Orsova": (44.72, 22.40),
             "Drencova": (44.67, 21.78), "Moldova Veche": (44.72, 21.63), "Bazias": (44.81, 21.38)}
    import datetime as _dt2
    def sun_elev(lat, lon):
        import math
        n = _dt2.datetime.utcnow()
        doy = n.timetuple().tm_yday
        hr = n.hour + n.minute / 60.0
        g = 2 * math.pi / 365 * (doy - 1 + (hr - 12) / 24)
        decl = 0.006918 - 0.399912 * math.cos(g) + 0.070257 * math.sin(g) - 0.006758 * math.cos(2 * g) + 0.000907 * math.sin(2 * g)
        eqt = 229.18 * (0.000075 + 0.001868 * math.cos(g) - 0.032077 * math.sin(g) - 0.014615 * math.cos(2 * g) - 0.040849 * math.sin(2 * g))
        tst = hr * 60 + eqt + 4 * lon
        ha = math.radians(tst / 4 - 180)
        la = math.radians(lat)
        ce = math.sin(la) * math.sin(decl) + math.cos(la) * math.cos(decl) * math.cos(ha)
        return math.degrees(math.asin(max(-1, min(1, ce))))
    def yr(lat, lon):
        req = urllib.request.Request("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.2f&lon=%.2f" % (lat, lon),
                                     headers={"User-Agent": "CaviarWeather/1.0 github.com/Caviarfishing/caviar"})
        with urllib.request.urlopen(req, timeout=30) as r:
            ts = json.loads(r.read().decode())["properties"]["timeseries"]
        now = ts[0]["data"]
        det = now["instant"]["details"]
        sym = ((now.get("next_1_hours") or now.get("next_6_hours") or {}).get("summary") or {}).get("symbol_code", "")
        p0 = det.get("air_pressure_at_sea_level")
        p6 = None
        for t in ts[:8]:
            if t["time"] >= (_dt2.datetime.utcnow() + _dt2.timedelta(hours=6)).strftime("%Y-%m-%dT%H"):
                p6 = t["data"]["instant"]["details"].get("air_pressure_at_sea_level"); break
        days = {}
        wday = {}
        dsym = {}
        drain = {}
        for t in ts:
            loc = _dt2.datetime.strptime(t["time"][:19], "%Y-%m-%dT%H:%M:%S") + _dt2.timedelta(hours=2)
            k = loc.strftime("%d")
            wday[k] = ["Lu", "Ma", "Mi", "Jo", "Vi", "Sa", "Du"][loc.weekday()]
            n1 = t["data"].get("next_1_hours")
            n6 = t["data"].get("next_6_hours")
            if n1:
                drain[k] = drain.get(k, 0) + ((n1.get("details") or {}).get("precipitation_amount") or 0)
            elif n6 and t["time"][11:13] in ("00", "06", "12", "18"):
                drain[k] = drain.get(k, 0) + ((n6.get("details") or {}).get("precipitation_amount") or 0)
            sc = ((n6 or n1 or {}).get("summary") or {}).get("symbol_code")
            if sc and (k not in dsym or 9 <= loc.hour <= 15):
                if k not in dsym or abs(loc.hour - 12) < dsym[k][1]:
                    dsym[k] = (sc, abs(loc.hour - 12))
            v = t["data"]["instant"]["details"].get("air_temperature")
            if v is None: continue
            days.setdefault(k, []).append(v)
        keys = list(days.keys())[:5]
        def kind(sm):
            sm = (sm or "").split("_")[0]
            if "thunder" in sm: return 4
            if "snow" in sm: return 5
            if "rain" in sm or "sleet" in sm: return 3
            if "fog" in sm: return 6
            if sm == "cloudy": return 2
            if sm == "partlycloudy": return 1
            return 0
        rain = sum(((t["data"].get("next_1_hours") or {}).get("details") or {}).get("precipitation_amount", 0) for t in ts[:24])
        return {"t": ri(det.get("air_temperature")), "ws": ri((det.get("wind_speed") or 0) * 3.6),
                "wd": ri(det.get("wind_from_direction")), "p": ri(p0),
                "pt": None if (p0 is None or p6 is None) else ri(p6 - p0),
                "s": sym.split("_")[0], "nt": 1 if sun_elev(lat, lon) < -1 else 0, "r": round(rain, 1),
                "d": keys, "x": [ri(max(days[k])) for k in keys], "n": [ri(min(days[k])) for k in keys],
                "w": [wday.get(k, k) for k in keys], "k": [max(kind((dsym.get(k) or ("", 0))[0]), 3 if drain.get(k, 0) >= 1 else 0) if kind((dsym.get(k) or ("", 0))[0]) < 3 else kind((dsym.get(k) or ("", 0))[0]) for k in keys],
                "rr": [round(drain.get(k, 0), 1) for k in keys]}
    for x in g["s"]:
        c = COORD.get(x["n"])
        if not c: continue
        try:
            x["m"] = yr(*c)
        except Exception as e:
            print("yr EROARE", x["n"], e)
    with open(os.path.join(OUT, "garmin.json"), "w", encoding="utf-8") as f:
        json.dump(g, f, ensure_ascii=True, separators=(",", ":"))
    print("garmin OK", len(g["s"]))
except Exception as e:
    print("garmin EROARE", e)
