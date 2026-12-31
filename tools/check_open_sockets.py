"""A bounded, loopback-only overlap check for a running copy of this project."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from http.client import HTTPConnection, HTTPException
import json
from time import perf_counter


def probe(port=8080, count=260):
    if not (1 <= count <= 300 and 1 <= port <= 65535):
        raise ValueError('Use 1 to 300 clients and a valid local port')
    # Prevent http.client from silently reopening a socket after the first pass.
    def request(pair):
        client, prior = pair
        try:
            if prior is not None:
                client.auto_open = 0
                if client.sock is not prior or prior.fileno() < 0:
                    return None
            client.request('GET', '/api/health', headers={'Connection':'keep-alive'})
            response = client.getresponse()
            body = response.read(65537)
            if len(body) > 65536 or response.status != 200 or not isinstance(json.loads(body),dict):
                return None
            if prior is None and (response.will_close or client.sock is None):
                return None
            # The server may legitimately close the socket after its second reply.
            return client.sock if prior is None else True
        except (OSError, HTTPException, ValueError):
            return None

    with ExitStack() as cleanup:
        clients = [HTTPConnection('127.0.0.1',port,timeout=5) for _ in range(count)]
        for client in clients:
            cleanup.callback(client.close)
        start = perf_counter()
        with ThreadPoolExecutor(max_workers=min(32,count)) as pool:
            first = list(pool.map(request,[(client,None) for client in clients]))
            midpoint = perf_counter()
            # A full barrier before pass two. No retries or replacement sockets.
            survivors = [(client, sock) for client,sock in zip(clients,first) if sock is not None]
            second = list(pool.map(request,survivors))
        return dict(target=count, retained_after_first=len(survivors),
                    confirmed_overlap=sum(r is True for r in second),
                    first_phase_seconds=round(midpoint-start,4),
                    total_seconds=round(perf_counter()-start,4))


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--port',type=int,default=8080)
    cli.add_argument('--clients',type=int,default=260)
    opts=cli.parse_args()
    outcome=probe(opts.port,opts.clients)
    print(json.dumps(outcome,indent=2))
    if outcome['confirmed_overlap'] != outcome['target']:
        raise SystemExit('Target unconfirmed. Check keep-alive limits, worker capacity and timeouts.')
