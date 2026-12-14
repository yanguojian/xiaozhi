"""Forward the private XiaoZhi preview and TURN endpoints over SSH."""

import argparse
import getpass
from pathlib import Path
import socket
from socketserver import BaseRequestHandler, ThreadingTCPServer
import sys
import threading

import paramiko


def send_until_eof(source, destination, close_write):
    try:
        while data := source.recv(65536):
            destination.sendall(data)
    except (OSError, EOFError, paramiko.SSHException):
        pass
    finally:
        try:
            close_write()
        except (OSError, EOFError, paramiko.SSHException):
            pass


class Forward(BaseRequestHandler):
    def handle(self):
        port = self.server.server_address[1]
        try:
            channel = self.server.transport.open_channel(
                "direct-tcpip", ("127.0.0.1", port), self.client_address, timeout=10,
            )
        except (OSError, paramiko.SSHException) as error:
            print(f"Forward {port}: {error}", file=sys.stderr, flush=True)
            return
        with channel:
            incoming = threading.Thread(
                target=send_until_eof, args=(self.request, channel, channel.shutdown_write), daemon=True,
            )
            incoming.start()
            send_until_eof(channel, self.request, lambda: self.request.shutdown(socket.SHUT_WR))
            incoming.join(timeout=2)


class ForwardServer(ThreadingTCPServer):
    daemon_threads = True
    allow_reuse_address = True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("--user", required=True)
    parser.add_argument("--password-stdin", action="store_true")
    args = parser.parse_args()
    ssh = paramiko.SSHClient()
    ssh.load_system_host_keys(str(Path.home() / ".ssh" / "known_hosts"))
    password = sys.stdin.readline().rstrip("\r\n") if args.password_stdin else getpass.getpass("SSH password: ")
    servers = []
    try:
        ssh.connect(args.host, username=args.user, password=password, timeout=12, allow_agent=False, look_for_keys=False)
        transport = ssh.get_transport()
        transport.set_keepalive(20)
        for port in (18010, 18013, 18016):
            server = ForwardServer(("127.0.0.1", port), Forward)
            server.transport = transport
            servers.append((server, threading.Thread(target=server.serve_forever, daemon=True)))
        for _, thread in servers:
            thread.start()
        print("Ready: http://127.0.0.1:18010/turn.html", flush=True)
        while transport.is_active():
            threading.Event().wait(1)
    except KeyboardInterrupt:
        pass
    finally:
        for server, thread in servers:
            if thread.is_alive():
                server.shutdown()
            server.server_close()
        ssh.close()


if __name__ == "__main__":
    main()
