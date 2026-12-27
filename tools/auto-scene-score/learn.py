#!/usr/bin/env python3
"""Learns Auto Scene's label weights (SceneWeightsTable.kt) from the recordings.

    python3 learn.py choose     cross-validation inside the learning photos (no photographer on both sides)
    python3 learn.py write      learns from all learning photos and writes SceneWeightsTable.kt

It learns from the Open Images photos only. The "test-" photos in manifest-2.csv come from other sources; nothing here
learns from them or scores them. Score them with SceneScoreTest, which runs the app's own code, then report.py.
"""
import csv, gzip, hashlib, json, os, re, sys
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
DIRECTOR = os.path.join(HERE, '../../engine/director/src/main/kotlin/com/s25studio/engine/director')
T = {r['id']: r for f in ('manifest.csv', 'manifest-2.csv') for r in csv.DictReader(open(f'{HERE}/{f}'))}
AUTHOR = {r['id']: r['author'] for f in ('credits.csv', 'sources-2.csv') for r in csv.DictReader(open(f'{HERE}/{f}'))}


def group(i):
    return AUTHOR.get(i.removesuffix('-dim')) or i.removesuffix('-dim')


def keywords():
    """The label words of SceneClassifier.kt, so labels never seen in learning still count for their scene."""
    s = open(f'{DIRECTOR}/SceneClassifier.kt').read()
    s = s[s.index('subjectKeywords'):s.index('artworkWords')]
    return {t: re.findall(r'"([^"]+)"', w) for t, w in re.findall(r'SubjectType\.(\w+) to listOf\((.*?)\),\n', s, re.S)}


def matches(text, word):
    if text == word: return True
    w = [x for x in re.split(r'[ \-/,]', text) if x]; p = word.split(' ')
    if len(p) == 1: return any(x in (word, word + 's', word + 'es') for x in w)
    return any(w[k:k + len(p)] == p for k in range(len(w) - len(p) + 1))


KW = keywords()
USE, REG, DROP = ('kw',), 5e-4, .3
CLASSES = list(KW) + ['SCREEN', 'GENERAL']
PEOPLE = ('PERSON', 'GROUP')
# Evidence of people: may only speak for a person or a group, never for another scene.
PEOPLE_FEATURES = ('face', 'facesFew', 'faces3', 'faceArea', 'faceCentre', 'people', 'peopleSeen')


def features(o, use):
    """Must stay the same as SceneWeights.features() in Kotlin."""
    d = {}
    def top(k, v): d[k] = max(d.get(k, 0), v)
    for l in o.get('labels', []):
        net = l['source'].startswith('EfficientNet'); s = 'net' if net else 'ml'; t = l['text'].lower(); c = l['confidence']
        if c < (.15 if net else .3): continue
        top(f'{s}:{t}', c)
        if 'kw' in use:
            for k, ws in KW.items():
                if any(matches(t, w) for w in ws): top(f'{s}={k}', c)
    f = o.get('faces') or []
    if f:
        area = [(b['right'] - b['left']) * (b['bottom'] - b['top']) for b in f]
        d['face'] = 1.; d['facesFew'] = float(len(f) < 3); d['faces3'] = float(len(f) >= 3); d['faceArea'] = min(max(area) * 5, 1)
        b = f[area.index(max(area))]; cx, cy = (b['left'] + b['right']) / 2, (b['top'] + b['bottom']) / 2
        if max(area) >= .015 and abs(cx - .5) < .2 and abs(cy - .45) < .25: d['faceCentre'] = 1.
    r = o.get('regions')
    if r: d['sky'], d['water'], d['people'] = r['sky'], r['water'], r['person']
    if r and r['sky'] >= .2: d['skySeen'] = 1.
    if r and r['water'] >= .12: d['waterSeen'] = 1.
    if r and r['person'] >= .08: d['peopleSeen'] = 1.
    # The light level is only tried in "choose": it was judged by eye, and it hardly helped.
    if 'ev' in use and o.get('ev') is not None:
        d['dark'] = min(max((8 - o['ev']) / 8, 0), 1); d['bright'] = min(max((o['ev'] - 8) / 6, 0), 1)
    return d


def load():
    O = {}
    for f in ('observations.jsonl.gz', 'observations-2.jsonl.gz'):
        for l in gzip.open(f'{HERE}/{f}', 'rt') if os.path.exists(f'{HERE}/{f}') else ():
            x = json.loads(l)
            if x['id'] in T and not T[x['id']]['set'].startswith(('test-', 'fresh-', 'round3-')): O[x['id']] = {**x['obs'], 'ev': float(T[x['id']]['ev'])}
    return O


def fit(X, Y, reg, names, steps=400):
    """Softmax regression without a bias: with no evidence every scene is equally likely, whatever the photo set's mix."""
    w = (Y / Y.sum(1, keepdims=True) / np.sqrt(Y.sum(0).clip(1))).sum(1); w = (w / w.mean())[:, None]
    W = np.zeros((X.shape[1], Y.shape[1])); m = v = 0
    rows = [names.index(k) for k in PEOPLE_FEATURES if k in names]
    yes = [CLASSES.index(c) for c in PEOPLE]; no = [j for j in range(len(CLASSES)) if j not in yes]
    for t in range(1, steps + 1):
        p = softmax(X @ W); q = p * Y; q /= q.sum(1, keepdims=True)
        g = X.T @ (w * (p - q)) / len(X) + reg * W
        m = .9 * m + .1 * g; v = .999 * v + .001 * g * g
        W -= .05 * (m / (1 - .9 ** t)) / (np.sqrt(v / (1 - .999 ** t)) + 1e-8)
        W[np.ix_(rows, yes)] = W[np.ix_(rows, yes)].clip(0); W[np.ix_(rows, no)] = W[np.ix_(rows, no)].clip(None, 0)
    return W


def softmax(s):
    p = np.exp(s - s.max(1, keepdims=True)); return p / p.sum(1, keepdims=True)


COPIES, BALANCE = 5, True


def examples(O, ids, use, drop, seed=0):
    """Each photo as recorded, plus copies with random labels missing (and once without regions): the phone's
    live view gives fewer and other labels than a finished photo, so no scene may hang on a single one."""
    rng = np.random.default_rng(seed); out = []
    for i in ids:
        o = O[i]; out.append((i, features(o, use)))
        for c in range(1, COPIES):
            few = [l for l in o.get('labels', []) if rng.random() >= drop]
            out.append((i, features({**o, 'labels': few, 'ev': o['ev'] + rng.normal(0, 2.5), 'regions': None if c == 1 else o['regions']}, use)))
    return out


def train(O, ids, use, reg, drop):
    ex = examples(O, ids, use, drop); n = {}
    for i, d in ex[::COPIES]:
        for k in d: n.setdefault(k, set()).add(i.removesuffix('-dim'))
    names = sorted(k for k in n if len(n[k]) >= 3); at = {k: j for j, k in enumerate(names)}
    X = np.zeros((len(ex), len(names)))
    for r, (_, d) in enumerate(ex):
        for k, v in d.items():
            if k in at: X[r, at[k]] = v
    Y = np.array([[c in T[i]['exact'].split('|') for c in CLASSES] for i, _ in ex], float)
    return names, fit(X, Y, reg, names)


def predict(model, ds):
    names, W = model
    return softmax(np.array([[d.get(k, 0) for k in names] for d in ds]) @ W)


def report(name, ids, P):
    ok = np.array([CLASSES[j] in T[i]['exact'].split('|') for i, j in zip(ids, P.argmax(1))]); m = P.max(1); dim = np.array([i.endswith('-dim') for i in ids])
    gen = P.argmax(1) == CLASSES.index('GENERAL')
    for lab, s in (('photos', ~dim), ('dim', dim)):
        print(f'{name:32s}{lab:7s} best guess {100*ok[s].mean():.1f} | ' + '  '.join(
            f'>={t}: {100*(ok&(m>=t))[s].mean():.1f}/{100*((m<t)|(gen&~ok))[s].mean():.1f}/{100*(~ok&(m>=t)&~gen)[s].mean():.1f}' for t in (.4, .45, .5, .55, .6)))


def main():
    O = load(); ids = sorted(O)
    print(f'{len(ids)} recordings to learn from')
    if sys.argv[1] == 'choose':
        fold = [int(hashlib.sha256(group(i).encode()).hexdigest(), 16) % 5 for i in ids]
        for use, reg, drop in ((('kw',), 1e-3, .5), (('kw',), 5e-4, .5), (('kw',), 5e-4, .3), (('kw',), 3e-4, .3)):
            P = np.zeros((len(ids), len(CLASSES)))
            for k in range(5):
                m = train(O, [i for i, f in zip(ids, fold) if f != k], use, reg, drop); t = [n for n, f in enumerate(fold) if f == k]
                P[t] = predict(m, [features(O[ids[n]], use) for n in t])
            report(f'{"+".join(use)} reg {reg} drop {drop}', ids, P)
        return
    names, W = train(O, ids, USE, REG, DROP)
    q = np.round(W * 10).astype(int)
    rows = '\n'.join(f'{k}|' + ' '.join(map(str, r)) for k, r in zip(names, q))
    p = f'{DIRECTOR}/SceneWeightsTable.kt'
    open(p, 'w').write(f'''package com.s25studio.engine.director

/** Written by tools/auto-scene-score/learn.py from {len(set(i.removesuffix('-dim') for i in ids))} openly licensed photos; do not edit by hand. Tenths, one column per class. */
internal object SceneWeightsTable {{
    const val CLASSES = "{' '.join(CLASSES)}"
    const val ROWS = """
{rows}
"""
}}
''')
    print(len(names), 'features,', os.path.getsize(p), 'bytes')


if __name__ == '__main__': main()
