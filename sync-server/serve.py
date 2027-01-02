"""HTTPS-only entry point for the StillBrief IP pairing format."""
import argparse
import ipaddress
import os
import ssl
import threading
from http.server import ThreadingHTTPServer
from pathlib import Path
from server import Handler, Plans, access_token, certificate, write_pair


class Api(Handler):
    def do_GET(self):
        if self.path not in ('/api/pair', '/api/plans', '/api/focus', '/api/relay', '/api/relay/desktop', '/api/briefs'):
            self.reply(404, {})
            return
        super().do_GET()


class Server(ThreadingHTTPServer):
    # The TLS handshake must run in a worker so one idle client cannot stall pairing.
    capacity = threading.BoundedSemaphore(18)
    request_queue_size = 32

    def process_request(self, request, address):
        if not self.capacity.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, address)
        except RuntimeError:
            self.capacity.release()
            raise

    def process_request_thread(self, request, address):
        try:
            request.settimeout(6)
            with self.context.wrap_socket(request, server_side=True) as stream:
                self.finish_request(stream, address)
        except (ssl.SSLError, TimeoutError, ConnectionError):
            pass
        finally:
            request.close()
            self.capacity.release()


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--ip', type=ipaddress.IPv4Address, required=True)
    parser.add_argument('--port', type=int, default=443)
    parser.add_argument('--data', type=Path, required=True)
    args = parser.parse_args()
    if not 1 <= args.port <= 65535 or args.ip.is_unspecified or args.ip.is_multicast:
        parser.error('Expected a reachable IPv4 address and valid TCP port')
    os.umask(0o077)
    root = args.data
    token = access_token(root)
    ip = str(args.ip)
    context, pem = certificate(root, ip)
    bind = ip if args.ip.is_loopback else '0.0.0.0'
    origin = 'https://' + ip + ('' if args.port == 443 else ':' + str(args.port))
    with Server((bind, args.port), Api) as service:
        service.context = context
        service.profile = dict(url=origin, token=token, certificate=pem)
        service.auth = ('Bearer ' + token).encode()
        service.plans = Plans(root)
        write_pair(root, service.profile)
        print('StillBrief ready at', origin, flush=True)
        service.serve_forever()
