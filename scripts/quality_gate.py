#!/usr/bin/env python3
"""Quality Gate: сравнение текущих показателей с исходной оценкой (docs/QUALITY.md, раздел 5).

  python3 scripts/quality_gate.py build/quality.json config/quality/baseline.json

Завершается с кодом 1, если нарушено хотя бы одно условие. Условия, которые
проверяет сам Maven (тесты, критические нарушения PMD), здесь дублируются,
чтобы отчёт о допуске был в одном месте.
"""
import json
import sys

MIN_LINES_TOTAL = 80.0   # паспорт проекта: покрытие не ниже 80 %
MIN_LINES_SCORING = 80.0 # модуль расчёта баллов — не ниже 80 %
BRANCH_TOLERANCE = 1.0   # допустимое снижение покрытия ветвлений, п.п.


def main():
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    cur = json.load(open(sys.argv[1], encoding="utf-8"))
    base = json.load(open(sys.argv[2], encoding="utf-8"))["values"]

    checks = []

    def check(name, ok, detail):
        checks.append((name, ok, detail))

    v = cur["violations"]
    check("QG-2 Нет критических нарушений PMD (приоритет 1–2)", v["critical"] == 0, f"{v['critical']}")
    check("QG-3 Существенных нарушений (приоритет 3) не больше исходного",
          v["major"] <= base["violations_major"], f"{v['major']} (было {base['violations_major']})")
    c = cur["cyclomatic"]
    check("QG-4 Методов со сложностью ≥ 10 не больше исходного",
          c["over_limit"] <= base["methods_cc_over_10"], f"{c['over_limit']} (было {base['methods_cc_over_10']})")
    d = cur["duplication"]
    check("QG-5 Блоков дублирования (CPD ≥ 100 токенов) не больше исходного",
          d["blocks"] <= base["duplication_blocks"], f"{d['blocks']} (было {base['duplication_blocks']})")
    cov = cur["coverage"]
    lines, branches = cov["total"]["lines"], cov["total"]["branches"]
    scoring = cov["packages"].get("scoring", {}).get("lines") or 0
    check("QG-6 Покрытие строк ≥ 80 %, scoring ≥ 80 %",
          lines >= MIN_LINES_TOTAL and scoring >= MIN_LINES_SCORING, f"всего {lines} %, scoring {scoring} %")
    check("QG-7 Покрытие ветвлений не снизилось более чем на 1 п.п.",
          branches >= base["coverage_branches"] - BRANCH_TOLERANCE,
          f"{branches} % (было {base['coverage_branches']} %)")

    width = max(len(n) for n, _, _ in checks)
    for name, ok, detail in checks:
        print(f"{'OK  ' if ok else 'FAIL'} {name.ljust(width)}  {detail}")
    failed = [n for n, ok, _ in checks if not ok]
    if failed:
        print(f"\nQuality Gate не пройден: {len(failed)} условие(й). Описание — docs/QUALITY.md, раздел 5.")
        return 1
    print("\nQuality Gate пройден.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
