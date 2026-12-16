"""Rebuild the Fabric port from an installed 26.1.2 Fabric client, without starting it."""

import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parent
RESOURCES = ROOT / "src/main/resources"
TESTS = (
    "city.CityDataRoundTripTest",
    "city.CityLedgerTest",
    "building.OfficialBuildingCatalogTest",
    "fabric.CityTerritoryMapTest",
    "fabric.BankTest",
    "fabric.ProductionTest",
    "fabric.OfficeTest",
    "city.CitizenLifeTest",
    "city.PlanningOrderTest",
    "city.CitizenSkinTest",
    "fabric.CitizenVoiceTest",
)


def library_path(record):
    artifact = record.get("downloads", {}).get("artifact", {}).get("path")
    if artifact:
        return Path(artifact)
    group, name, version, *classifier = record["name"].split(":")
    suffix = "-" + classifier[0] if classifier else ""
    return Path(group.replace(".", "/")) / name / version / f"{name}-{version}{suffix}.jar"


def windows_library(record):
    rules = record.get("rules", [])
    allowed = not rules
    for rule in rules:
        system = rule.get("os", {})
        if system.get("name", "windows") != "windows" or rule.get("features"):
            continue
        if system.get("arch", "amd64") in ("amd64", "x86_64"):
            allowed = rule["action"] == "allow"
    return allowed


def classpath(args, work):
    profile = args.profile.resolve()
    descriptor = profile / (profile.name + ".json")
    info = json.loads(descriptor.read_text(encoding="utf-8-sig"))
    if "inheritsFrom" in info:
        raise SystemExit("Expected a fully resolved profile with its own client JAR and libraries.")
    base = args.libraries or profile.parent.parent / "libraries"
    jars = [base / library_path(lib) for lib in info["libraries"]
            if windows_library(lib) and ":natives-" not in lib["name"]]
    jars.append(profile / (profile.name + ".jar"))
    api = args.fabric_api or profile / "mods/fabric-api-0.148.2+26.1.2.jar"
    missing = [str(path) for path in [*jars, api] if not path.is_file()]
    if missing:
        raise SystemExit("Missing dependencies:\n" + "\n".join(missing))
    with zipfile.ZipFile(api) as archive:
        metadata = json.loads(archive.read("fabric.mod.json"))
        for index, entry in enumerate(metadata["jars"]):
            target = work / f"api-{index}.jar"
            target.write_bytes(archive.read(entry["file"]))
            jars.append(target)
    return [path.resolve() for path in jars]


def run_java(tool, options, work):
    # Argument files avoid the Windows command line length limit on large mod packs.
    argfile = work / "options.txt"
    argfile.write_text("\n".join('"' + str(x).replace("\\", "/") + '"' for x in options),
                       encoding="utf-8")
    subprocess.run([tool, "@" + str(argfile)], check=True, cwd=work)


def compile_java(javac, source, output, jars, work):
    output.mkdir()
    files = sorted((ROOT / source).rglob("*.java"))
    run_java(javac, ["-proc:none", "-encoding", "UTF-8", "-cp", os.pathsep.join(map(str, jars)),
                     "-d", output, *files], work)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--profile", type=Path, required=True, help="Local Windows x64 Fabric client directory")
    parser.add_argument("--libraries", type=Path, help="Minecraft libraries folder")
    parser.add_argument("--fabric-api", type=Path, help="Fabric API JAR including its nested modules")
    parser.add_argument("--java-home", type=Path, help="JDK 25 directory (defaults to PATH)")
    args = parser.parse_args()
    java = args.java_home / "bin/java.exe" if args.java_home else shutil.which("java")
    javac = args.java_home / "bin/javac.exe" if args.java_home else shutil.which("javac")
    if not java or not javac:
        raise SystemExit("JDK 25 is required. Specify --java-home or add its bin folder to PATH.")
    version = json.loads((RESOURCES / "fabric.mod.json").read_text(encoding="utf-8"))["version"]
    output = ROOT / "build/libs" / f"simukraft-fabric-{version}.jar"
    with tempfile.TemporaryDirectory(prefix="simukraft-build-") as scratch:
        work = Path(scratch)
        jars = classpath(args, work)
        classes, tests = work / "main", work / "tests"
        compile_java(javac, "src/main/java", classes, jars, work)
        compile_java(javac, "src/test/java", tests, [classes, *jars], work)
        test_cp = os.pathsep.join(map(str, [tests, classes, RESOURCES, *jars]))
        for test in TESTS:
            # The Windows launcher may decode @files with a different charset than javac.
            subprocess.run([java, "-ea", "-cp", test_cp, "common.cn.nsimu.simukraft." + test, work],
                           check=True, cwd=work)
            print(f"PASS {test}", flush=True)
        output.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(work / output.name, "w", zipfile.ZIP_DEFLATED) as jar:
            for directory in (classes, RESOURCES):
                for file in sorted(directory.rglob("*")):
                    if file.is_file():
                        jar.write(file, file.relative_to(directory).as_posix())
            jar.write(ROOT / "LICENSE", "LICENSE")
        shutil.copyfile(work / output.name, output)
    print(output)


if __name__ == "__main__":
    main()
