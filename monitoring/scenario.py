#!/usr/bin/env python3
"""Учебная нагрузка: критичный сценарий «достижение от черновика до баллов» в цикле.

Создаёт через API программу, сотрудника, РОП, директора, показатель и период (если их ещё нет),
затем повторяет: сотрудник создаёт достижение с подтверждением и отправляет, РОП проверяет,
директор утверждает, сотрудник смотрит свои баллы. Каждый шаг пишется в CSV для расчёта SLI.

Только для локальной или учебной среды: создаёт тестовых пользователей и данные.
    python3 monitoring/scenario.py --base http://localhost:8080 --admin-password <пароль> --minutes 10
Зависимостей нет, нужен только Python 3.10+.
"""
import argparse
import csv
import http.cookiejar
import json
import sys
import time
import urllib.error
import urllib.request
import uuid

PASSWORD = "Scenario-Pass-1"


class Client:
    def __init__(self, base):
        self.base = base.rstrip("/")
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def _csrf(self):
        for cookie in self.jar:
            if cookie.name == "XSRF-TOKEN":
                return cookie.value
        self.call("GET", "/api/auth/csrf")
        return next((c.value for c in self.jar if c.name == "XSRF-TOKEN"), "")

    def call(self, method, path, body=None, timeout=60):
        data = None if body is None else json.dumps(body).encode()
        request = urllib.request.Request(self.base + path, data=data, method=method)
        request.add_header("Content-Type", "application/json")
        if method != "GET":
            request.add_header("X-XSRF-TOKEN", self._csrf())
        started = time.monotonic()
        try:
            with self.opener.open(request, timeout=timeout) as response:
                status, raw = response.status, response.read()
        except urllib.error.HTTPError as error:
            status, raw = error.code, error.read()
        except Exception:  # обрыв соединения, таймаут
            status, raw = 0, b""
        elapsed = time.monotonic() - started
        try:
            payload = json.loads(raw) if raw else None
        except ValueError:
            payload = None
        return status, payload, elapsed


def login(base, user, password, new_password=None):
    client = Client(base)
    status, _, _ = client.call("POST", "/api/auth/login", {"login": user, "password": password})
    if status != 200 and new_password:
        status, _, _ = client.call("POST", "/api/auth/login", {"login": user, "password": new_password})
        return client if status == 200 else None
    if status == 200 and new_password:
        changed, body, _ = client.call("POST", "/api/auth/password", {"currentPassword": password, "newPassword": new_password})
        if changed != 204:
            sys.exit(f"Новый пароль администратора не принят ({changed}): {body}")
    return client if status == 200 else None


def user(login_name, last_name, roles, categories, program, review):
    return {"lastName": last_name, "firstName": "Тест", "middleName": None, "login": login_name, "roles": roles,
            "categories": categories, "departmentId": None, "position": None, "programIds": [program],
            "reviewProgramIds": review, "permissions": [], "managerId": None, "externalId": None,
            "password": PASSWORD}


def setup(base, admin_login, admin_password, suffix, admin_new_password=None):
    # Первый администратор обязан сменить выданный пароль: на новом стенде передайте --admin-new-password
    admin = login(base, admin_login, admin_password, admin_new_password)
    if admin is None:
        sys.exit("Не удалось войти администратором")
    _, program, _ = admin.call("POST", "/api/programs", {"code": f"T-{suffix}", "name": f"Нагрузка {suffix}", "topIt": False})
    program_id = program["id"]
    for login_name, last, roles, cats, review in [
        (f"emp-{suffix}", "Сотрудник", ["EMPLOYEE"], ["PPS"], []),
        (f"rop-{suffix}", "Проверяющий", ["REVIEWER"], ["ROP"], [program_id]),
        (f"dir-{suffix}", "Директор", ["DIRECTOR"], [], []),
    ]:
        admin.call("POST", "/api/users", user(login_name, last, roles, cats, program_id, review))
    _, indicator, _ = admin.call("POST", "/api/indicators", {
        "code": f"Н-{suffix}"[:20], "name": "Статья (учебная нагрузка)", "category": "PPS", "evaluationType": "POINTS",
        "unit": "статья", "basePoints": 10, "accrualMethod": "INDIVIDUAL", "achievementType": "PUBLICATION",
        "coefficient": 1, "requiresProgram": False, "evidence": "Ссылка", "evidenceRequired": True,
        "validFrom": "2026-01-01"})
    _, period, _ = admin.call("POST", "/api/periods", {
        "name": f"Нагрузка {suffix}", "type": "CUSTOM", "startDate": "2026-01-01", "endDate": "2026-12-31"})
    return indicator["id"], period["id"]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://localhost:8080")
    parser.add_argument("--admin-login", default="admin")
    parser.add_argument("--admin-password", required=True)
    parser.add_argument("--admin-new-password", help="сменить выданный пароль администратора при первом входе")
    parser.add_argument("--minutes", type=float, default=10)
    parser.add_argument("--pause", type=float, default=1.0, help="пауза между итерациями, секунд")
    parser.add_argument("--out", default="scenario.csv")
    args = parser.parse_args()

    suffix = uuid.uuid4().hex[:6]
    indicator, period = setup(args.base, args.admin_login, args.admin_password, suffix, args.admin_new_password)
    employee = login(args.base, f"emp-{suffix}", PASSWORD, PASSWORD + "x")
    rop = login(args.base, f"rop-{suffix}", PASSWORD, PASSWORD + "x")
    director = login(args.base, f"dir-{suffix}", PASSWORD, PASSWORD + "x")

    deadline = time.time() + args.minutes * 60
    with open(args.out, "w", newline="") as file:
        out = csv.writer(file)
        out.writerow(["time", "iteration", "step", "status", "seconds"])
        iteration = 0
        while time.time() < deadline:
            iteration += 1
            doi = f"10.5555/load.{suffix}.{iteration}"
            steps = []
            status, created, sec = employee.call("POST", "/api/achievements", {
                "indicatorId": indicator, "periodId": period, "title": f"Нагрузочная статья {iteration}",
                "eventDate": "2026-06-15", "identifierType": "DOI", "identifier": doi, "programId": None,
                "discipline": None, "description": None, "quantity": None, "coauthors": [], "ownerId": None,
                "basis": None})
            steps.append(("create", status, sec))
            if status == 201:
                url = f"/api/achievements/{created['id']}"
                for name, client, method, path, body in [
                    ("evidence", employee, "POST", url + "/evidence", {"docType": "Статья", "url": f"https://doi.org/{doi}", "requisites": None}),
                    ("submit", employee, "POST", url + "/submit", None),
                    ("review", rop, "POST", url + "/review", {"comment": "Проверено: не повтор"}),
                    ("approve", director, "POST", url + "/approve", {"comment": None}),
                    ("scores", employee, "GET", f"/api/scores/my?periodId={period}", None),
                ]:
                    status, _, sec = client.call(method, path, body)
                    steps.append((name, status, sec))
                    if status >= 400 or status == 0:
                        break
            now = time.strftime("%H:%M:%S")
            for name, status, sec in steps:
                out.writerow([now, iteration, name, status, f"{sec:.3f}"])
            file.flush()
            ok = all(0 < s < 400 for _, s, _ in steps)
            print(f"{now} #{iteration} {'ok' if ok else 'FAIL'} " + " ".join(f"{n}={s}" for n, s, _ in steps), flush=True)
            time.sleep(args.pause)


if __name__ == "__main__":
    main()
