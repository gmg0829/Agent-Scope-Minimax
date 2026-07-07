#!/usr/bin/env python3
"""
Minimal Maven-shade-equivalent fat jar builder for the code-assistant demo.

Inputs:
  - root_dir: project root containing target/classes
  - repo_dir: local Maven repo (already populated)
  - extra_classpath: additional jars beyond what's in repo_dir/io/agentscope etc.
  - out_jar: path of the resulting fat jar
  - main_class: Main-Class manifest entry

Behavior:
  - Recursively gather every entry under target/classes
  - For every dependency jar, copy entries into the fat jar
    - META-INF/*.SF / *.DSA / *.RSA excluded (signature files)
    - META-INF/services/* entries are concatenated across jars (shade behavior)
    - For duplicate non-service entries, the first occurrence wins
      (consistent with shade for most cases; reversible resources are skipped)
  - Write META-INF/MANIFEST.MF with Main-Class
"""
import argparse
import os
import sys
import zipfile
import io


EXCLUDE_PREFIXES = (
    "org/apache/maven/plugins/",  # maven plugin impls
    "org/apache/maven/maven-plugin-api/",
    "org/apache/maven/maven-model/",
    "org/apache/maven/maven-core/",
    "org/apache/maven/maven-settings/",
    "org/apache/maven/maven-settings-builder/",
    "org/apache/maven/maven-repository-metadata/",
    "org/apache/maven/maven-artifact/",
    "org/apache/maven/maven-aether-provider/",
    "org/apache/maven/maven-builder-support/",
    "org/apache/maven/maven-resolver-provider/",
    "org/apache/maven/resolver/",
    "org/apache/maven/wagon/",
    "org/sonatype/",
    "com/google/inject/",
    "javax/inject/",
    "aopalliance/",
    "org/eclipse/sisu/",
    "org/codehaus/plexus/",
    "org/fusesource/",
    "backport-util-concurrent/",
    "net/bytebuddy/",
    "org/junit/",
)


def collect_jars(repo_dir, extra_classpath):
    jars = []
    for root, _, files in os.walk(repo_dir):
        # Skip Maven's own plugins / infra
        rel = os.path.relpath(root, repo_dir).replace(os.sep, "/")
        if any(rel.startswith(p) for p in EXCLUDE_PREFIXES):
            continue
        for f in files:
            if f.endswith(".jar"):
                jars.append(os.path.join(root, f))
    jars.extend(extra_classpath or [])
    # Stable order for reproducibility
    jars = sorted(set(jars))
    return jars


def build_fat_jar(classes_root, jars, out_jar, main_class, services_concat=True):
    seen = set()
    services = {}  # service_name -> list of content blocks
    resources = []  # other entries collected later (to keep services merged at end)

    def add_bytes(zf, name, data):
        zi = zipfile.ZipInfo(name)
        zi.compress_type = zipfile.ZIP_DEFLATED
        zf.writestr(zi, data)

    with zipfile.ZipFile(out_jar, "w", compression=zipfile.ZIP_DEFLATED) as out:
        # 1. application classes from target/classes
        for root, _, files in os.walk(classes_root):
            for f in files:
                full = os.path.join(root, f)
                rel = os.path.relpath(full, classes_root).replace(os.sep, "/")
                if rel in seen:
                    continue
                seen.add(rel)
                with open(full, "rb") as fp:
                    add_bytes(out, rel, fp.read())

        # 2. dependency jars
        for jar in jars:
            with zipfile.ZipFile(jar, "r") as zin:
                for info in zin.infolist():
                    if info.is_dir():
                        continue
                    name = info.filename
                    if name.startswith("META-INF/") and (
                        name.endswith(".SF")
                        or name.endswith(".DSA")
                        or name.endswith(".RSA")
                        or name == "META-INF/MANIFEST.MF"
                        or name == "META-INF/INDEX.LIST"
                    ):
                        continue
                    # Merge service files (META-INF/services/<interface>)
                    if (
                        services_concat
                        and name.startswith("META-INF/services/")
                        and not name.endswith("/")
                    ):
                        with zin.open(info) as fp:
                            content = fp.read().decode("utf-8", errors="replace")
                        services.setdefault(name, []).append(content)
                        continue
                    if name in seen:
                        continue
                    seen.add(name)
                    with zin.open(info) as fp:
                        add_bytes(out, name, fp.read())

        # 3. write merged service files
        for name, blocks in services.items():
            merged = "\n".join(b.rstrip() for b in blocks).rstrip() + "\n"
            add_bytes(out, name, merged.encode("utf-8"))

        # 4. write MANIFEST.MF last
        manifest_lines = ["Manifest-Version: 1.0", f"Main-Class: {main_class}"]
        manifest_body = "\r\n".join(manifest_lines) + "\r\n"
        zi = zipfile.ZipInfo("META-INF/MANIFEST.MF")
        zi.compress_type = zipfile.ZIP_DEFLATED
        out.writestr(zi, manifest_body.encode("utf-8"))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--classes", required=True)
    ap.add_argument("--repo", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--main-class", required=True)
    ap.add_argument("--extra-cp", nargs="*", default=[])
    args = ap.parse_args()

    jars = collect_jars(args.repo, args.extra_cp)
    print(f"[fat-jar] {len(jars)} dependency jars")
    for j in jars:
        print(f"  - {j}")
    os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
    build_fat_jar(args.classes, jars, args.out, args.main_class)
    size = os.path.getsize(args.out)
    print(f"[fat-jar] wrote {args.out} ({size} bytes)")


if __name__ == "__main__":
    main()
