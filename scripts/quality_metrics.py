#!/usr/bin/env python3
"""Сбор показателей качества кода бэкенда (семинары 15–16, docs/QUALITY.md).

Читает отчёты, которые уже построил Maven, и ничего не запускает сам:
  app/target/ruleset/pmd.xml   — нарушения правил (config/pmd/ruleset.xml)
  app/target/ruleset/cpd.xml   — дублирование (CPD, от 100 токенов)
  app/target/metrics/pmd.xml   — сложность и размер каждого метода (config/pmd/metrics.xml)
  app/target/site/jacoco/jacoco.csv — покрытие тестами

Порядок:
  ./mvnw -B verify
  ./mvnw -B -pl app -DskipTests compile pmd:pmd -Dquality.ruleset=metrics
  python3 scripts/quality_metrics.py --json build/quality.json

Вывод — таблица в Markdown и (по --json) машинный формат для quality_gate.py.
"""
import argparse
import csv
import json
import re
import statistics
import sys
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

PMD_NS = {"p": "http://pmd.sourceforge.net/report/2.0.0"}
SRC = "app/src/main/java/ru/fa/kpi/"
CC_LIMIT = 10          # порог метода, тот же, что в ruleset.xml
CLASS_LINES_LIMIT = 300


def package_of(path: str) -> str:
    tail = path.replace("\\", "/").split("ru/fa/kpi/")[-1]
    return tail.split("/")[0] if "/" in tail else "(корень)"


def short(path: str) -> str:
    return path.replace("\\", "/").split("ru/fa/kpi/")[-1]


def violations(root: Path):
    tree = ET.parse(root / "app/target/ruleset/pmd.xml").getroot()
    result = []
    for f in tree.findall("p:file", PMD_NS):
        for v in f.findall("p:violation", PMD_NS):
            result.append({
                "file": short(f.get("name")),
                "line": int(v.get("beginline")),
                "rule": v.get("rule"),
                "priority": int(v.get("priority")),
                "message": (v.text or "").strip(),
            })
    return result


def duplications(root: Path):
    tree = ET.parse(root / "app/target/ruleset/cpd.xml").getroot()
    result = []
    for d in tree.iter():
        if d.tag.endswith("duplication"):
            files = [(short(f.get("path")), int(f.get("line")), int(f.get("endline")))
                     for f in d if f.tag.endswith("file")]
            result.append({"lines": int(d.get("lines")), "tokens": int(d.get("tokens")), "files": files})
    return result


def complexity(root: Path):
    tree = ET.parse(root / "app/target/metrics/pmd.xml").getroot()
    methods, ncss = [], []
    rx_cc = re.compile(r"The (method|constructor) '([^']+)' has a cyclomatic complexity of (\d+)")
    rx_ncss = re.compile(r"The (method|constructor) '([^']+)' has a NCSS line count of (\d+)")
    for f in tree.findall("p:file", PMD_NS):
        for v in f.findall("p:violation", PMD_NS):
            text = (v.text or "").strip()
            m = rx_cc.search(text)
            if m:
                methods.append({"file": short(f.get("name")), "name": m.group(2), "cc": int(m.group(3))})
            m = rx_ncss.search(text)
            if m:
                ncss.append(int(m.group(3)))
    return methods, ncss


def coverage(root: Path):
    rows = list(csv.DictReader(open(root / "app/target/site/jacoco/jacoco.csv", encoding="utf-8")))
    per_pkg = defaultdict(lambda: [0, 0, 0, 0])
    for r in rows:
        pkg = r["PACKAGE"].split("ru.fa.kpi")[-1].strip(".") or "(корень)"
        pkg = pkg.split(".")[0]
        a = per_pkg[pkg]
        a[0] += int(r["LINE_MISSED"]); a[1] += int(r["LINE_COVERED"])
        a[2] += int(r["BRANCH_MISSED"]); a[3] += int(r["BRANCH_COVERED"])
    total = [sum(a[i] for a in per_pkg.values()) for i in range(4)]

    def pct(missed, covered):
        return round(100.0 * covered / (missed + covered), 1) if missed + covered else None

    return ({k: {"lines": pct(a[0], a[1]), "branches": pct(a[2], a[3])} for k, a in sorted(per_pkg.items())},
            {"lines": pct(total[0], total[1]), "branches": pct(total[2], total[3])})


def sizes(root: Path):
    per_pkg = defaultdict(lambda: {"files": 0, "lines": 0})
    big = []
    for p in sorted((root / SRC).rglob("*.java")):
        n = sum(1 for _ in open(p, encoding="utf-8"))
        pkg = package_of(str(p))
        per_pkg[pkg]["files"] += 1
        per_pkg[pkg]["lines"] += n
        if n > CLASS_LINES_LIMIT:
            big.append({"file": short(str(p)), "lines": n})
    return dict(sorted(per_pkg.items())), big


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--json", help="куда записать результат в JSON")
    args = ap.parse_args()
    root = Path(args.root)

    viol = violations(root)
    dups = duplications(root)
    methods, ncss = complexity(root)
    cov_pkg, cov_total = coverage(root)
    size_pkg, big = sizes(root)
    total_lines = sum(v["lines"] for v in size_pkg.values())
    dup_lines = sum(d["lines"] * len(d["files"]) for d in dups)
    by_prio = Counter(v["priority"] for v in viol)
    ccs = [m["cc"] for m in methods]
    complex_methods = sorted((m for m in methods if m["cc"] >= CC_LIMIT), key=lambda m: -m["cc"])

    result = {
        "cyclomatic": {
            "methods": len(ccs),
            "avg": round(statistics.mean(ccs), 2),
            "max": max(ccs),
            "over_limit": len(complex_methods),
            "over_limit_list": complex_methods,
        },
        "duplication": {
            "blocks": len(dups),
            "lines": dup_lines,
            "percent": round(100.0 * dup_lines / total_lines, 2),
            "list": dups,
        },
        "violations": {
            "total": len(viol),
            "critical": by_prio[1] + by_prio[2],
            "major": by_prio[3],
            "minor": by_prio[4] + by_prio[5],
            "per_kloc": round(1000.0 * len(viol) / total_lines, 1),
            "by_rule": dict(Counter(v["rule"] for v in viol).most_common()),
            "list": viol,
        },
        "coverage": {"total": cov_total, "packages": cov_pkg},
        "size": {
            "files": sum(v["files"] for v in size_pkg.values()),
            "lines": total_lines,
            "avg_method_ncss": round(statistics.mean(ncss), 1),
            "classes_over_300": big,
            "packages": size_pkg,
        },
    }

    if args.json:
        Path(args.json).parent.mkdir(parents=True, exist_ok=True)
        Path(args.json).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")

    out = sys.stdout
    c, d, v, s = result["cyclomatic"], result["duplication"], result["violations"], result["size"]
    print("| Показатель | Значение |", file=out)
    print("|---|---|", file=out)
    print(f"| Цикломатическая сложность: методов / средняя / макс. | {c['methods']} / {c['avg']} / {c['max']} |", file=out)
    print(f"| Методов со сложностью ≥ {CC_LIMIT} | {c['over_limit']} |", file=out)
    print(f"| Дублирование (CPD ≥ 100 токенов): блоков / строк / % | {d['blocks']} / {d['lines']} / {d['percent']} % |", file=out)
    print(f"| Нарушения PMD: всего / крит. (1–2) / сущ. (3) / замеч. (4–5) | {v['total']} / {v['critical']} / {v['major']} / {v['minor']} |", file=out)
    print(f"| Нарушений на 1000 строк | {v['per_kloc']} |", file=out)
    print(f"| Покрытие строк / ветвлений | {cov_total['lines']} % / {cov_total['branches']} % |", file=out)
    print(f"| Размер: файлов / строк / средний метод (NCSS) | {s['files']} / {s['lines']} / {s['avg_method_ncss']} |", file=out)
    print(f"| Классов длиннее {CLASS_LINES_LIMIT} строк | {len(big)} ({', '.join(b['file'] + ' — ' + str(b['lines']) for b in big)}) |", file=out)
    print("\nМетоды со сложностью ≥ 10:", ", ".join(f"{m['file']}#{m['name']} ({m['cc']})" for m in complex_methods))
    print("Нарушения по правилам:", ", ".join(f"{k} {n}" for k, n in v["by_rule"].items()))
    print("Покрытие по пакетам:", ", ".join(f"{k} {x['lines']}/{x['branches']}" for k, x in cov_pkg.items()))



if __name__ == "__main__":
    main()
