#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Собирает проверяемый справочник МНН RxNorm + русские метки Wikidata.

Источники:
  * RxNorm REST, tty=IN (список нормализованных действующих веществ):
    https://rxnav.nlm.nih.gov/REST/allconcepts.json?tty=IN
  * Wikidata SPARQL: русская и английская метки + ATC-код (P267).
    Скрипт сохраняет только одноимённые RxNorm IN и только близкую
    транслитерацию русского написания, чтобы не заносить торговые бренды.

Это индекс действующих веществ, НЕ список зарегистрированных в Таджикистане
торговых упаковок. Дозировка/форма намеренно пустые; проверка провизора нужна.
"""
from __future__ import annotations
import csv, json, re, urllib.parse, urllib.request
from difflib import SequenceMatcher
from pathlib import Path

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "data/incoming/rxnorm_atc.csv"
RX_URL = "https://rxnav.nlm.nih.gov/REST/allconcepts.json?tty=IN"
WD_QUERY = '''SELECT ?en ?ru ?atc WHERE {
  ?item wdt:P267 ?atc; rdfs:label ?ru, ?en.
  FILTER(LANG(?ru)="ru" && LANG(?en)="en")
  FILTER(REGEX(STR(?atc),"^[ABCDGHJLMNPRSV][0-9]{2}[A-Z]{2}[0-9]{2}$"))
}'''
WD_URL = "https://query.wikidata.org/sparql?format=json&query=" + urllib.parse.quote(WD_QUERY)
ATC = re.compile(r"^[ABCDGHJLMNPRSV][0-9]{2}[A-Z]{2}[0-9]{2}$")
CYR = re.compile(r"[А-Яа-яЁё]")
TRANS = str.maketrans({"а":"a","б":"b","в":"v","г":"g","д":"d","е":"e","ё":"yo","ж":"zh","з":"z","и":"i","й":"y","к":"k","л":"l","м":"m","н":"n","о":"o","п":"p","р":"r","с":"s","т":"t","у":"u","ф":"f","х":"h","ц":"ts","ч":"ch","ш":"sh","щ":"shch","ъ":"","ы":"y","ь":"","э":"e","ю":"yu","я":"ya","β":"beta","α":"alpha","γ":"gamma"})

def en_norm(s: str) -> str:
    return re.sub(r"[^a-z0-9]", "", s.casefold().replace("β","beta").replace("α","alpha").replace("γ","gamma"))
def ru_norm(s: str) -> str:
    return re.sub(r"[^а-я0-9]", "", s.casefold().replace("ё","е"))
def translit(s: str) -> str:
    return en_norm(s.translate(TRANS))
def get(url: str, accept: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent":"Dorukhona catalog importer/1.0 (https://github.com/)", "Accept":accept})
    with urllib.request.urlopen(req, timeout=120) as r: return r.read()

def main() -> None:
    # Не дублируем национальный список, список WHO eEML и прежнее ручное
    # дополнение. Сравниваем русские наименования/МНН после нормализации.
    existing=set()
    for filename in ("tj_moh.csv", "who_eml.csv", "curated_common.csv"):
        path=ROOT / "data/incoming" / filename
        if not path.exists(): continue
        with path.open(encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                for key in ("name_ru","active_ingredient_ru"):
                    if row.get(key): existing.add(ru_norm(row[key]))
    rx = json.loads(get(RX_URL,"application/json"))["minConceptGroup"]["minConcept"]
    wd_json = json.loads(get(WD_URL,"application/sparql-results+json"))
    labels = {}
    for b in wd_json["results"]["bindings"]:
        row = {k:b[k]["value"] for k in ("en","ru","atc")}
        if ATC.fullmatch(row["atc"]) and CYR.search(row["ru"]):
            labels.setdefault(en_norm(row["en"]), []).append(row)
    output=[]; seen=set()
    for ingredient in rx:
        en=ingredient["name"]
        candidates=[]
        for row in labels.get(en_norm(en), []):
            score=SequenceMatcher(None,en_norm(en),translit(row["ru"])).ratio()
            if score >= 0.72:
                candidates.append((score,row))
        if not candidates: continue
        _, best=max(candidates,key=lambda pair:pair[0])
        # Исправляем очевидные смешения латинских/кириллических знаков и
        # греческую букву в русской метке; это имена МНН, не торговые бренды.
        fixes={
            "mолиндон":"Молиндон",
            "β-каротин":"бета-каротин",
            "амфотерицин B":"амфотерицин В",
            "витамин E":"витамин Е",
            "иделалиcиб":"иделалисиб",
            "интерферон бета-1a":"интерферон бета-1а",
        }
        best={**best,"ru":fixes.get(best["ru"],best["ru"])}
        key=ru_norm(best["ru"])
        if not key or key in seen or key in existing: continue
        seen.add(key)
        output.append({"name_ru":best["ru"],"name_en":en,"atc_code":best["atc"]})
    output.sort(key=lambda x:x["name_ru"].casefold())
    OUT.parent.mkdir(parents=True,exist_ok=True)
    with OUT.open("w",encoding="utf-8-sig",newline="") as f:
        w=csv.DictWriter(f,fieldnames=["name_ru","name_en","atc_code"],lineterminator="\n")
        w.writeheader(); w.writerows(output)
    print(f"Сохранено {len(output)} МНН: {OUT}")

if __name__ == "__main__": main()
