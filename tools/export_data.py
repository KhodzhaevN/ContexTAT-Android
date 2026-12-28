"""Данные для Android из программы для ПК: фразовые глаголы со значениями и уровни слов.

Запуск рядом с репозиторием ContexTAT: python tools/export_data.py ../ContexTAT
"""
import json
import os
import random
import re
import sys

pc = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else "../ContexTAT")
sys.path.insert(0, pc)
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
assets = os.path.join(here, "app", "src", "main", "assets")
tests = os.path.join(here, "app", "src", "test", "resources")

from contextat import ingame, phrasal, srs, textpick, translate  # noqa: E402

with open(os.path.join(assets, "phrasals.tsv"), "w", encoding="utf-8", newline="\n") as f:
    # наборы слов для правил поиска: «@имя · слова»; правила — phrasal._match и _is_noun
    for name in ("GAP_STOP", "PLACE", "NOUN_START", "NOT_OBJECT", "BEFORE_NOUN", "BEFORE_BACK"):
        f.write(f"@{name}\t" + " ".join(sorted(getattr(phrasal, name if name != "NOT_OBJECT" else "_NOT_OBJECT"))) + "\n")
    # глагол целиком · признаки · формы глагола · значения: перевод|корни|соседи, через «;;»
    # признаки: s — разделяемый, a — «at» после него значит направление, t — «to» перед дополнением,
    # o — после него нет дополнения, n — после него не бывает the/my…
    for key, ru in phrasal.PHRASALS.items():
        forms = " ".join(sorted(phrasal._forms(key.split()[0])))
        senses = ";;".join("|".join(s) for s in phrasal._senses(key))
        flags = "".join(c for c, yes in (("s", ru.startswith("*")), ("a", key in phrasal.LITERAL_AT), ("t", key in phrasal.TO_NOUN),
                                         ("o", key in phrasal.NO_OBJECT), ("n", key in phrasal.NO_NOUN)) if yes)
        f.write("\t".join((key, flags or "-", forms, senses)) + "\n")

from wordfreq import top_n_list, zipf_frequency  # noqa: E402

LV = {"A1": 1, "A2": 2, "B1": 3, "B2": 4, "C1": 5}
with open(os.path.join(assets, "levels.tsv"), "w", encoding="utf-8", newline="\n") as f:
    n = 0
    for w in top_n_list("en", 30000):
        if re.fullmatch(r"[a-z][a-z'-]*", w) and zipf_frequency(w, "en") >= 3.3:
            f.write(f"{w}\t{LV[translate.level(w)]}\n")
            n += 1
print("слов с уровнями:", n)

# примеры, на которых проверяется, что телефон считает так же, как компьютер
rng = random.Random(3)
cards = []
c = srs.new_state()
for i in range(300):
    if i % 12 == 0:
        c = srs.new_state()
    r, now = rng.randint(1, 4), 1_798_000_000.0 + i
    n2 = srs.schedule(c, r, now)
    cards.append({"card": c, "rating": r, "now": now, "next": n2})
    c = n2
lines = ["He gave up smoking.", "Give up now!", "The plane took off at noon.", "Take your shoes off.", "Pick the box up and run.",
         "We ran out of food.", "I look forward to it.", "She looked up at the sky.", "Turn it down, please.", "Come on!", "They broke up last year",
         "He ran into the old castle.", "Wake up early.", "don't put up with this", "Get out of here!", "The bomb went off."]
trs = {"The plane took off at noon.": "Самолёт взлетел в полдень.", "Take your shoes off.": "Снимите обувь.", "He gave up smoking.": "Он бросил курить."}
# те же правила на глаголах из всего словаря: рядом, с дополнением, перед местом, существительным и «to»
shapes = ["He {f} {r}.", "They {f} {r} the old gate.", "Don't {v} it {r}!", "She {f} the box {r} the table.", "It was a {v} {r}.",
          "Make me {v} {r} now.", "I {f} him {r}, {f} {r} again.", "We {f} {r} to see him.", "You {f} her {r} yesterday", "My {v} {r} there"]
keys = sorted(phrasal.PHRASALS)
for i in range(420):
    key = keys[i * 2 % len(keys)]
    v, rest = key.split(" ", 1)
    lines.append(shapes[i % len(shapes)].format(v=v, r=rest, f=rng.choice(sorted(phrasal._forms(v)))))
ph = [{"text": t, "tr": trs.get(t, ""), "groups": [[k, idx, phrasal.sense(t, idx[0], trs.get(t, "")), phrasal.ordered(t, idx[0], trs.get(t, ""))]
                                                   for k, idx in phrasal.groups(t)]} for t in lines]
text = "Hello, Mr. Fox! \"Where is the castle?\" he asked. It's far… Don't go."
sent = [[i, *textpick.sentence_of_token(text, i)] for i in range(12)]
norm = [[s, textpick.normalize(s)] for s in ("Castles", "don't", "give up", "co-op!", "Éclair", "  Two  words ", "It’s", "42 cats")]
# живые субтитры: та же фраза с шумом распознавания или уже другая, печатается ли текст
phrases = ["The ghost disappeared behind the wall.", "Where are you going?", "I never said that!\nDid I?", "Welcome to the dungeon, crawler.", "Run!", "",
           "You can't be serious about this, are you?", "Get out of here before it's too late", "...", "Take your shoes off."]
live = []
for i in range(240):
    a = rng.choice(phrases)
    b = list(rng.choice(phrases) if i % 6 == 0 else a)
    for _ in range(rng.randint(0, 5)):
        if b and rng.random() < 0.5:
            b[rng.randrange(len(b))] = rng.choice("ilo1 aet")
        elif b and rng.random() < 0.5:
            del b[rng.randrange(len(b))]
        else:
            b.insert(rng.randint(0, len(b)), rng.choice("il1 aet."))
    b = "".join(b)
    if i % 5 == 0:
        a = a[:rng.randint(0, len(a))]
    live.append([a, b, textpick.same_text(a, b), textpick.is_growing(a, b)])

# вопрос по слову прямо в субтитрах: какую карточку выбрать
pool = [("wander", ""), ("siege", ""), ("stop", ""), ("give up", ""), ("bury", ""), ("went", "go"), ("pick up", ""), ("by the way", ""), ("save", ""), ("run", ""), ("shoe", "")]
talk = ["Stop wandering around, we're under siege!", "They buried him at dawn.", "Never give up, soldier.", "Let's go now!", "Unstoppable.", "By the way, he's gone.",
        "She picked it up and left.", "Saving your game…", "He runs fast", "Take your shoes off.", "Don’t stop!", ""]
quiz = []
for i in range(200):
    deck = [{"id": k + 1, "term": t, "base": b, "state": rng.choice(["new", "learning", "review", "relearning"])} for k, (t, b) in enumerate(rng.sample(pool, rng.randint(0, 8)))]
    asked = {c["term"]: float(rng.randint(0, 1000)) for c in deck if rng.random() < 0.3}
    line, now, last = rng.choice(talk), 1000.0, rng.choice([0.0, 0.0, 0.0, 970.0])
    got = ingame.pick(line, deck, asked, now, last)
    quiz.append({"text": line, "cards": [[c["id"], c["term"], c["base"], c["state"]] for c in deck], "asked": asked, "now": now, "last": last, "want": got["id"] if got else 0})

with open(os.path.join(tests, "core_cases.json"), "w", encoding="utf-8", newline="\n") as f:
    json.dump({"srs": cards, "phrasal": ph, "text": text, "sentences": sent, "normalize": norm, "live": live, "ingame": quiz}, f, ensure_ascii=False, indent=0)
