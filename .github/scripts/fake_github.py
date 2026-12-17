#!/usr/bin/env python3
"""Serves what the loader asks GitHub for, on the loopback address, for the in-game checks.

  fake_github.py <dir> [--port 47900] [--tag ci] [--variant <n>] [--extras] [--no-digest] [--log <file>]

<dir> holds prometheus-core.jar, prometheus-probe.jar and patches.json. The games point the loader here with
-Dprometheus.core.url, patches.url, github.api and github.web (.github/scripts/verity_profile.sh), so stage 0 and the
core take their real paths: no core.path or patch.<repo>.path.

  - The core: GET /prometheusreengineering/prometheus-minecraft/releases/latest/download/prometheus-core.jar and its
    .sha256 (sha256sum's format), through the same two redirects as GitHub's (to releases/download/<tag>/, then to
    the file's storage).
  - patches.json: GET /patches.json, as raw.githubusercontent.com serves it.
  - A patch's tag check: HEAD or GET /prometheusreengineering/<repo>/releases/latest, a 302 to
    /prometheusreengineering/<repo>/releases/tag/<tag>, never followed by the core.
  - A patch's release: GET /api/repos/prometheusreengineering/<repo>/releases/latest, GitHub's JSON with tag_name and
    one asset (name, browser_download_url, digest "sha256:<hex>"), and the asset's download, redirected like the core's.

Only minecraft-probe has a release; anything else answers 404, as GitHub does for a repo without one. Every request
is logged, to stdout or --log.

For the relaunch job (a game started several times on one instance):
  - --variant <n> serves the core and the probe with one more entry (ci-variant-<n>.txt), so their hashes differ from
    the build's: a new release, as stage 0 and the core see it. With --tag, the probe's release is a new tag too.
  - --extras adds two patches to patches.json, both targeting stage 0 like the probe: probe-future (minCore 99.0.0, so
    the core skips it) and probe-broken (its release's jar isn't a jar, so loading it fails and the others still load).
  - --no-digest leaves the asset's digest out of the release JSON, as on releases made before GitHub added it: the core
    trusts the download, with a warning.

Only the standard library, so it runs on any runner. Stdlib's server modeled on the loader's two Java fakes
(stage0/src/test/.../FakeGitHub.java, core/src/test/.../FakeGitHub.java).
"""
import argparse
import hashlib
import json
import os
import sys
import tempfile
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import quote, urlsplit

OWNER = "prometheusreengineering"
LOADER = "prometheus-minecraft"
PROBE = "minecraft-probe"
CORE = "prometheus-core.jar"
PROBE_JAR = "prometheus-probe.jar"
FUTURE = "minecraft-probe-future"
BROKEN = "minecraft-probe-broken"
STAGE0 = "ing.prometheusreengineer.minecraft.loader.stage0.Stage0"


def with_variant(path, variant, out_dir):
    """A copy of the jar at path with one more entry, ci-variant-<variant>.txt: same classes, another hash."""
    out = os.path.join(out_dir, os.path.basename(path))
    with zipfile.ZipFile(path) as source, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as target:
        for item in source.infolist():
            target.writestr(item, source.read(item.filename))
        # a fixed date: the same variant is the same jar every time it's made, as one release is
        entry = zipfile.ZipInfo("ci-variant-%s.txt" % variant, date_time=(2020, 1, 1, 0, 0, 0))
        target.writestr(entry, "a new release for the relaunch job\n")
    return out


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as source:
        for block in iter(lambda: source.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def make_handler(folder, tag, base, log, variant=None, extras=False, digest=True):
    core = os.path.join(folder, CORE)
    probe = os.path.join(folder, PROBE_JAR)
    if variant:
        made = tempfile.mkdtemp(prefix="fake-github-")
        core = with_variant(core, variant, made)
        probe = with_variant(probe, variant, made)
    files = {
        CORE: core,
        CORE + ".sha256": None,  # made from the jar
        PROBE_JAR: probe,
        "patches.json": os.path.join(folder, "patches.json"),
    }
    # repository: its release's one jar (name, file)
    releases = {PROBE: (PROBE_JAR, probe)}
    patches_json = None
    if extras:
        broken = os.path.join(tempfile.mkdtemp(prefix="fake-github-"), "prometheus-probe-broken.jar")
        with open(broken, "wb") as out:
            out.write(b"not a jar\n")
        releases[FUTURE] = ("prometheus-probe-future.jar", probe)
        releases[BROKEN] = ("prometheus-probe-broken.jar", broken)
        with open(files["patches.json"], encoding="utf-8") as source:
            entries = json.load(source)
        entries.append({"name": "Probe from the future", "classPaths": [STAGE0], "repositoryName": FUTURE, "minCore": "99.0.0"})
        entries.append({"name": "Broken probe", "classPaths": [STAGE0], "repositoryName": BROKEN})
        patches_json = json.dumps(entries).encode("utf-8")
    for name, path in releases.values():
        files[name] = path
    core_sha256 = sha256(core)

    def release_json(repo):
        name, path = releases[repo]
        asset = {
            "name": name,
            "browser_download_url": "%s/%s/%s/releases/download/%s/%s" % (base, OWNER, repo, quote(tag), name),
            "content_type": "application/java-archive",
        }
        if digest:
            asset["digest"] = "sha256:" + sha256(path)
        return {"tag_name": tag, "name": tag, "assets": [asset]}

    class Handler(BaseHTTPRequestHandler):
        server_version = "FakeGitHub/1"
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *args):
            log.write("%s %s\n" % (self.log_date_time_string(), fmt % args))
            log.flush()

        def send(self, status, body=b"", headers=None, content_type="application/octet-stream"):
            self.send_response(status)
            for name, value in (headers or {}).items():
                self.send_header(name, value)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)

        def redirect(self, location):
            self.send(302, headers={"Location": location})

        def file(self, name):
            if name == CORE + ".sha256":
                return self.send(200, ("%s  %s\n" % (core_sha256, CORE)).encode("ascii"), content_type="text/plain")
            path = files.get(name)
            if path is None or not os.path.isfile(path):
                return self.send(404)
            with open(path, "rb") as source:
                body = source.read()
            self.send(200, body, content_type="application/json" if name.endswith(".json") else "application/octet-stream")

        def do_HEAD(self):
            self.do_GET()

        def do_GET(self):
            parts = [p for p in urlsplit(self.path).path.split("/") if p]
            # /patches.json
            if parts == ["patches.json"]:
                if patches_json is not None:
                    return self.send(200, patches_json, content_type="application/json")
                return self.file("patches.json")
            # /objects/<name>: where the release downloads end up, like GitHub's storage
            if len(parts) == 2 and parts[0] == "objects":
                return self.file(parts[1])
            # /api/repos/<owner>/<repo>/releases/latest
            if parts[:2] == ["api", "repos"] and len(parts) == 6 and parts[2] == OWNER and parts[4:] == ["releases", "latest"]:
                if parts[3] not in releases:
                    return self.send(404, b'{"message":"Not Found"}', content_type="application/json")
                return self.send(200, json.dumps(release_json(parts[3])).encode("utf-8"), content_type="application/json")
            if len(parts) >= 4 and parts[0] == OWNER and parts[2] == "releases":
                repo = parts[1]
                # /<owner>/<repo>/releases/latest: the tag check
                if parts[3:] == ["latest"]:
                    if repo not in releases:
                        return self.send(404)
                    return self.redirect("%s/%s/%s/releases/tag/%s" % (base, OWNER, repo, quote(tag)))
                # /<owner>/<repo>/releases/latest/download/<name>: the core's fixed URL
                if parts[3:5] == ["latest", "download"] and len(parts) == 6 and repo == LOADER:
                    return self.redirect("%s/%s/%s/releases/download/%s/%s" % (base, OWNER, repo, quote(tag), parts[5]))
                # /<owner>/<repo>/releases/download/<tag>/<name>
                if parts[3] == "download" and len(parts) == 6 and (repo == LOADER or repo in releases) and parts[4] == tag:
                    return self.redirect("%s/objects/%s" % (base, parts[5]))
            self.send(404)

    return Handler


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("folder")
    parser.add_argument("--port", type=int, default=47900)
    parser.add_argument("--tag", default="ci")
    parser.add_argument("--variant")
    parser.add_argument("--extras", action="store_true")
    parser.add_argument("--no-digest", dest="digest", action="store_false")
    parser.add_argument("--log")
    args = parser.parse_args(argv)
    for name in (CORE, PROBE_JAR, "patches.json"):
        if not os.path.isfile(os.path.join(args.folder, name)):
            parser.error("no %s in %s" % (name, args.folder))
    log = open(args.log, "a", encoding="utf-8") if args.log else sys.stdout
    base = "http://127.0.0.1:%d" % args.port
    handler = make_handler(args.folder, args.tag, base, log, args.variant, args.extras, args.digest)
    server = ThreadingHTTPServer(("127.0.0.1", args.port), handler)
    log.write("serving %s on %s, tag %s, variant %s, extras %s, digest %s\n"
              % (args.folder, base, args.tag, args.variant, args.extras, args.digest))
    log.flush()
    server.serve_forever()


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
