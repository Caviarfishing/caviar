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
    except Exception:
        g["z"] = ["+%d" % k for k in range(1, 6)]
    with open(os.path.join(OUT, "garmin.json"), "w", encoding="utf-8") as f:
        json.dump(g, f, ensure_ascii=True, separators=(",", ":"))
    print("garmin OK", len(g["s"]))
except Exception as e:
    print("garmin EROARE", e)
