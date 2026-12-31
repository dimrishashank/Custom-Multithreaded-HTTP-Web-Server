"""Check a five-workload ApacheBench report. Python 3.9+ with no dependencies."""
import argparse
import math
from pathlib import Path
import re

CASES = {
    '1': ('Static GET', '/index.html', 250, 10000),
    '2': ('Info v2', '/api/info', 250, 10000),
    '3': ('Echo POST', '/api/echo', 250, 10000),
    '4a': ('Cache off', '/index.html', 100, 5000),
    '4b': ('Cache on', '/index.html', 100, 5000),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def parse(text):
    blocks = re.split(r'^===\s*(\d+[a-z]?)\)\s*', text, flags=re.M)
    require('Linux' in blocks[0], 'Missing Linux platform header')
    rows = {}
    for key, block in zip(blocks[1::2], blocks[2::2]):
        require(key in CASES and key not in rows, f'Duplicate or unexpected case {key}')
        name, path, clients, count = CASES[key]

        def field(label, cast=int, optional=False):
            values = re.findall('^' + re.escape(label) + r':[ \t]*(\S+)', block, re.M)
            if optional and not values:
                return None
            require(len(values) == 1, f'{name}: missing or repeated {label}')
            return cast(values[0])

        require(field('Document Path', str) == path, f'{name}: route mismatch')
        require(field('Server Hostname', str) == '127.0.0.1', f'{name}: expected loopback')
        require(field('Concurrency Level') == clients, f'{name}: unexpected concurrency')
        require(field('Complete requests') == count, f'{name}: incomplete workload')
        require(field('Failed requests') == 0, f'{name}: request failures')
        for label in ['Non-2xx responses', 'Write errors']:
            require(field(label, optional=True) in [None, 0], f'{name}: {label}')
        require(field('Keep-Alive requests') == count, f'{name}: check keep-alive count')
        length = field('Document Length')
        require(length > 0 and field('HTML transferred') == length * count,
                f'{name}: body byte total does not match response lengths')
        rps = field('Requests per second', float)
        seconds = field('Time taken for tests', float)
        mean = re.findall(r'^Time per request:\s*([\d.]+)\s*\[ms\]\s*\(mean\)', block, re.M)
        require(len(mean) == 1, f'{name}: missing or repeated first time per request')
        ms = float(mean[0])
        require(all(math.isfinite(x) and x > 0 for x in [seconds, rps, ms]), f'{name}: invalid timing')
        # ab rounds elapsed time and mean to three decimals and throughput to two.
        require(abs(count/rps - seconds) <= .00051, f'{name}: rate/time mismatch')
        require(abs(1000*clients/rps - ms) <= .00055, f'{name}: rate/mean mismatch')
        times = []
        for p in [50, 95, 99, 100]:
            values = re.findall(rf'^[ \t]*{p}%[ \t]+(\d+)\b', block, re.M)
            require(len(values) == 1, f'{name}: missing or repeated p{p}')
            times.append(int(values[0]))
        require(times == sorted(times), f'{name}: invalid percentiles')
        rows[key] = (count, clients, seconds, rps, ms, *times, length)
    require(rows.keys() == CASES.keys(), 'Expected cases 1, 2, 3, 4a and 4b')
    require(rows['4a'][-1] == rows['4b'][-1], 'Cache cases differ in body size')
    return rows


def report(rows):
    lines = ['| Case | Requests | Clients | Seconds | req/s | Mean ms | p50 | p95 | p99 | Max ms | Body bytes |',
             '|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|']
    for key in CASES:
        vals = ' | '.join(map(str, rows[key]))
        lines.append(f'| {CASES[key][0]} | {vals} |')
    a, b = rows['4a'], rows['4b']
    lines += ['', f'{sum(v[0] for v in rows.values()):,} completed across five tests. '
              'Zero failed requests and no non-2xx responses reported.',
              '', f'Cache changes using the displayed figures, relative to cache off',
              f'- Time per request decreased by {(1-b[4]/a[4])*100:.2f}%.',
              f'- Throughput increased by {(b[3]/a[3]-1)*100:.2f}%.']
    if a[6]:
        lines.append(f'- p95 decreased by {(1-b[6]/a[6])*100:.2f}%.')
    lines += ['', 'A negative change reverses the direction indicated. '
              'These HTTP counters cannot establish network packet loss.']
    return '\n'.join(lines)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('log', type=Path, nargs='?', default=Path('benchmarks/linux_ab_results.txt'))
    try:
        print(report(parse(cli.parse_args().log.read_text(encoding='utf-8-sig'))))
    except (OSError, ValueError) as exc:
        cli.error(str(exc))
