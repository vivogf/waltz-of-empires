"""Rebuild the Russian S6 balance report from all preregistered raw game rows."""
import csv
import hashlib
import json
import math
from pathlib import Path
import statistics
import subprocess


TIMING = {"secs", "test_think_median", "test_think_max"}


def stable_rows(rows):
    return [{k: v for k, v in r.items() if k not in TIMING}
            for r in sorted(rows, key=lambda r: int(r["game"]))]


def digest(rows):
    return hashlib.sha256(json.dumps(stable_rows(rows), sort_keys=True).encode()).hexdigest()


def wilson(k, n):
    p, z = k / n, 1.96
    den = 1 + z * z / n
    center = (p + z * z / (2 * n)) / den
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / den
    return p, max(0, center - half), min(1, center + half)


def mean_ci(values):
    m = statistics.mean(values)
    half = 1.96 * statistics.stdev(values) / math.sqrt(len(values))
    return m, max(0, m - half), min(1, m + half)


def summarize(rows, total):
    nations = sorted(k[3:] for k in rows[0] if k.startswith("sc_"))
    powers = {}
    for nation in nations:
        powers[nation] = {
            "solo": wilson(sum(r["winner"] == nation for r in rows), len(rows)),
            "draw": wilson(sum(not r["winner"] and int(r["sc_" + nation]) > 0 for r in rows), len(rows)),
            "share": mean_ci([int(r["sc_" + nation]) / total for r in rows]),
        }
    shares = {n: p["share"][0] for n, p in powers.items()}
    return {
        "games": len(rows),
        "powers": powers,
        "draw": wilson(sum(not r["winner"] for r in rows), len(rows)),
        "mostFavoured": [n for n, s in shares.items() if s == max(shares.values())],
        "leastFavoured": [n for n, s in shares.items() if s == min(shares.values())],
        "stableSHA256": digest(rows),
    }


def read_rows(path):
    with path.open(newline="") as f:
        return list(csv.DictReader(f))


def validate(rows, meta):
    assert len(rows) == 120, (meta["id"], "incomplete run", len(rows))
    assert sorted(int(r["game"]) for r in rows) == list(range(120)), meta["id"]
    for r in rows:
        assert int(r["seed"]) == 6000000 + int(r["game"]), meta["id"]
        counts = [int(r["sc_" + n]) for n in meta["nations"]]
        assert min(counts) >= 0 and sum(counts) <= meta["totalSCs"], (meta["id"], r)
        assert r["winner"] == "" or r["winner"] in meta["nations"], (meta["id"], r)
        if not r["winner"]:
            assert int(r["end_year"]) > meta["lastYear"], (meta["id"], "early stop", r)


def percent(triple):
    return f"{100 * triple[0]:.2f}% [{100 * triple[1]:.2f}; {100 * triple[2]:.2f}]"


def main():
    repo = Path(__file__).resolve().parents[2]
    results = repo / "bots/results"
    raw = subprocess.check_output(
        ["go", "run", "./cmd/corecli", "variants"], cwd=repo / "core", text=True)
    metadata = [m for m in json.loads(raw)["variants"] if m["id"] not in {"classical", "pure"}]
    runs = json.loads((results / "maps-runs.json").read_text())
    assert len(runs) == 11 and all(r["exit"] == 0 for r in runs), "full corrected plan did not finish"
    by_id = {r["map"]: r for r in runs}
    replay_run = json.loads((results / "maps-repro-run.json").read_text())
    assert replay_run["exit"] == 0
    first = read_rows(results / "maps-northseawars-first.csv")
    replay = read_rows(results / "maps-northseawars.csv")
    assert stable_rows(first) == stable_rows(replay), "northseawars stable rows differ"
    assert summarize(first, 15) == summarize(replay, 15), "northseawars metrics differ"
    spotchecks = json.loads((results / "maps-classical-spotchecks.json").read_text())
    report = [
        "# Баланс 11 карт: одинаковые продуктовые боты", "",
        "**Готово:** после исправления все 1320 партий на 11 картах завершились без ошибок.",
        "Точный повтор northseawars: ещё 120 полных партий, все игровые строки и итоговые числа совпали.",
        "Первая неудачная попытка сохранена: до исправления ancientmediterranean дал одну ошибку законности приказа.",
        "Ошибка не скрыта и не включена в итоговую исправленную выборку.", "",
        "## Версия и протокол", "",
        "Первый протокол: `cb88b53`. Исправление продукта: `b8be370`. Новый протокол до повторных измерений: `5d636f3`.",
        "Все 11 итоговых серий и повтор northseawars запущены на `5d636f3`, с одним кодом продуктового бота.",
        "Регистрация: `docs/bot-prereg.md`, раздел S6 и дополнение после незаконного конвоя.",
        "Все державы играют на уровне `normal`. На каждой карте 120 партий, seed `6000000…6000119`.",
        "Серии выполнялись последовательно, по 4 работника; seed и правила расчёта не менялись.",
        "Стенд вызывает `Variant.Start` и `Next`, не исследовательский Clone.",
        "Состояния сохраняют правила варианта: постройки где угодно и начальную фазу построек.",
        "Партия заканчивается одиночной победой либо после последней фазы предельного года реестра продукта.",
        "Стенд проверяет каждый выданный приказ через Validate, отсутствие дубликатов и сумму центров после каждой фазы.",
        "Он не фильтрует и не переписывает незаконные приказы. Любая такая ошибка прерывает серию.",
        "У всех 11 итоговых серий код выхода 0 и строка END с 120 партиями.", "",
        "## Метрики и ограничения", "",
        "В каждой ячейке: оценка и 95%-й доверительный интервал (ДИ).",
        "Одиночная победа: `winner` равен державе.",
        "Ничья державы: победителя нет, и у державы остался хотя бы один центр.",
        "Устранённая держава не получает ничью. Общая частота ничьих партии указана отдельно.",
        "ДИ частот: интервал Уилсона, z = 1,96.",
        "Доля центров: конечные центры державы / полное число центров карты, включая нейтральные.",
        "Это не SoS: победа не превращает долю центров в единицу.",
        "ДИ среднего: среднее ± 1,96 × выборочное sd / √120; границы ограничиваются [0; 1].",
        "Самая и наименее выгодная держава имеют максимальную и минимальную среднюю долю центров.",
        "При точном равенстве перечисляются все соответствующие державы.",
        "Порогов равенства держав нет. ДИ относятся к этим seed и этому боту, не к человеческому балансу.",
        "Перекос может отражать и особенности карты, и предпочтения продуктового бота.",
        "Эти партии проверяют стенд с продуктовым ботом, а не Android-интерфейс.", "",
        "## Команды", "",
        "Перед любой командой ниже, из корня репозитория:", "",
        "```sh",
        "cd bots",
        "export GOFLAGS=-buildvcs=false GOTOOLCHAIN=local",
        "```", "",
        "Выполняйте серии последовательно: одновременно не больше четырёх работников.",
        "Параметры всех команд зарегистрированы до измерений.",
        "Журналы и сырые CSV находятся в `bots/results/maps-*`.", "",
    ]
    summary = {}
    for m in metadata:
        id = m["id"]
        run = by_id[id]
        command = (f"go run ./cmd/run -exp prodaa -variant {id} -level normal -games 120 "
                   f"-maxyear {m['lastYear']} -seed0 6000000 -workers 4 -out results/maps-{id}.csv")
        assert run["cmd"] == command
        rows = read_rows(results / f"maps-{id}.csv")
        validate(rows, m)
        log = (results / f"maps-{id}.log").read_text()
        assert "END exp=prodaa level=normal games=120" in log
        assert "commit=5d636f3" in log and "panic" not in log and "internal:" not in log
        s = summarize(rows, m["totalSCs"])
        s.update(command=command, level="normal", errors=0, status="complete", codeCommit="5d636f3")
        summary[id] = s
        report += [
            f"## {id} — {m['nameRu']}", "", "```sh", command, "```", "",
            f"Партий: 120. Уровень: `normal`. Последний год: {m['lastYear']}. Ошибок: 0. Код выхода: 0.",
            f"Ничьи партии: {percent(s['draw'])}. Длительность первой исправленной серии: {run['wallTime']}.", "",
            "| Держава | Одиночные победы, ДИ 95% | Ничьи державы, ДИ 95% | Средняя доля центров, ДИ 95% |",
            "|---|---:|---:|---:|",
        ]
        for nation, p in s["powers"].items():
            report.append(f"| {nation} | {percent(p['solo'])} | {percent(p['draw'])} | {percent(p['share'])} |")
        report += [
            "",
            "Самая выгодная: " + ", ".join(s["mostFavoured"]) + ".",
            "Наименее выгодная: " + ", ".join(s["leastFavoured"]) + ".",
            f"Данные: `bots/results/maps-{id}.csv`; журнал: `bots/results/maps-{id}.log`.", "",
        ]
    pre_fix = {}
    for id in ("classical-fva", "classical-gvi", "coldwar"):
        old = read_rows(results / f"maps-pre-fix-{id}.csv")
        new = read_rows(results / f"maps-{id}.csv")
        pre_fix[id] = {"games": len(new), "identical": stable_rows(old) == stable_rows(new)}
    report += [
        "## Ошибка первой попытки и исправление", "",
        "До исправления древняя карта остановилась: партия 23, seed `6000023`, Fall 7, Carthage.",
        "Приказ `ber Convoy sag bal` не прошёл Validate: `ErrIllegalConvoyMove`; код выхода 1.",
        "Сохранены 23 завершённые строки: `bots/results/maps-ancientmediterranean-failed.csv` и `.log`.",
        "Первые серии остальных трёх карт: `maps-pre-fix-<id>.csv` и `.log`.",
        "Все коды выхода той попытки: `bots/results/maps-runs-pre-fix.json`.", "",
        "`ber`, `sag`, `bal` — базовые провинции, не части побережий.",
        "У Baleares флаги Land, Sea, Convoyable; флот там может участвовать в конвое.",
        "Options комбинирует доступные флоту концы маршрутов, но Validate проверяет полную пару концов.",
        "При флоте в Baleares поиск движка может выбрать короткий путь Saguntum–Baleares,",
        "который не выполняет требование конвоя через промежуточный флот.",
        "Без флота в Baleares тот же приказ через Berber Sea проходит Validate.",
        "Продуктовый планировщик ошибочно считал любой путь Options законным приказом.",
        "Теперь он проверяет кандидаты Convoy собственным валидатором движка до выбора общего плана.",
        "Исправление общее: без проверки имени карты, без изменения движка, графов или стенда.",
        "Планировщик может выбрать другой маршрут или приказ; готовые приказы стенд не изменяет.", "",
        "Регрессии сначала падали, затем прошли:",
        "- `TestAncientMediterraneanConvoySeedLegality`: исходный seed и ещё два, строгая проверка приказов до года 12.",
        "- `TestConvoyCandidatesValidateAtOccupiedArchipelago`: незаконный кандидат при занятом острове и законный при пустом.",
        "Существующий `TestConvoyToContinent` также прошёл; обычные конвои не запрещены.", "",
        "Один диагностический запуск старого кода через corecli завершился победой Persia в году 9.",
        "Его журнал `maps-ancientmediterranean-corecli.log` сохранён отдельно; он не входит в исправленные измерения.",
        "Успех corecli не отменял ошибку: движок может разрешать фазу с недействительным приказом.", "",
        "## Воздействие на классические проверки S4", "",
        "Повторены только зарегистрированные проверки по 14 партий, не полные 504 партии.",
        "Сравнение — с первыми 14 строками исходных S4 CSV по номеру партии.",
        "Исключены только поля времени `secs`, `test_think_median`, `test_think_max`.",
        "Данные: `bots/results/maps-classical-spotchecks.json` и `maps-classical-spotcheck-<level>.csv` / `.log`.", "",
        "| Уровень | Средний SoS до | Средний SoS после | Совпали все 14 игровых строк |",
        "|---|---:|---:|---|",
    ]
    for level, s in spotchecks.items():
        report.append(f"| {level} | {s['beforeMeanTestSoS']:.12f} | {s['afterMeanTestSoS']:.12f} | {'Да' if s['identical'] else 'Нет'} |")
    for s in spotchecks.values():
        report += ["", "```sh", s["command"], "```", ""]
    report += [
        "Это точное совпадение данного поднабора, не доказательство неизменности всех возможных классических партий.",
        "Все три ранее завершённые карты всё равно повторены на исправленном коде:", "",
        "| Карта | Повторено партий | Совпали игровые строки до и после |", "|---|---:|---|",
    ]
    for id, s in pre_fix.items():
        report.append(f"| {id} | {s['games']} | {'Да' if s['identical'] else 'Нет'} |")
    report += [
        "", "## Точный повтор northseawars", "",
        "Команда из раздела northseawars выполнена второй раз без изменения параметров или пути вывода.",
        "Первый CSV и журнал заранее скопированы в `maps-northseawars-first.csv` и `.log`.",
        "Повторные данные находятся в `maps-northseawars.csv` и `.log`.",
        f"Оба запуска завершили 120 партий, код выхода 0; повтор занял {replay_run['wallTime']}.",
        "Все 120 игровых строк совпали точно после сортировки по `game`, без трёх полей реального времени.",
        "Все 12 метрик держав и их 24 границы ДИ совпали; общая частота ничьих и её ДИ тоже совпали.",
        "SHA-256 нормализованных строк первого и второго запуска:", f"`{digest(replay)}`.", "",
        "Повторить расчёт отчёта, валидацию данных и проверку воспроизводимости из корня репозитория:", "",
        "```sh", "cd bots",
        "GOFLAGS=-buildvcs=false GOTOOLCHAIN=local uv run --no-project --python 3.13 analysis/maps_balance.py", "```", "",
        "Проверяются полнота 120 уникальных партий на карту, seed, победители, сумма центров и конечный год ничьих.",
        "Неокруглённые числа: `bots/results/maps-summary.json`.",
        "Сравнение первых трёх карт: `bots/results/maps-pre-fix-comparison.json`.", "",
    ]
    (repo / "docs/maps-balance.md").write_text("\n".join(report))
    (results / "maps-summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n")
    (results / "maps-pre-fix-comparison.json").write_text(json.dumps(pre_fix, indent=2) + "\n")
    print("11/11 maps: 1320 complete games, zero corrected-run errors; exact northseawars replay matches")


if __name__ == "__main__":
    main()
