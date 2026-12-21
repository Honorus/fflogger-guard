import argparse
import hashlib
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile
import urllib.request
import xml.etree.ElementTree as ET
import zipfile


PROJECT = Path(__file__).resolve().parent
WORK = PROJECT / ".build"
OUTPUT = WORK / "artifacts"
SDK = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
           or Path.home() / "Library/Android/sdk")
TOOLS = SDK / "build-tools/37.0.0"
ANDROID = SDK / "platforms/android-36/android.jar"
VERSION = "102.0.0"
MAVEN = "https://repo.maven.apache.org/maven2/io/github/libxposed"
DEPS = {
    "api": "423484a6e1807e7a423c4b88fcd8176d104318259d91791877fed88fe91479d0",
    "interface": "4e0b76d6050be1d3dc0d35525180ad7d9b60a47fd8d8fe1d18c2bdc840be9ddb",
    "service": "a665e4af4638924047f5d5cb610553e15bc2c0ea2ce64a27afb6dee257ff014c",
}
KEYDIR = WORK / "signing"
ALIAS = "ig-logger-debug"
KEY = KEYDIR / (ALIAS + ".p12")
PASSWORD = KEYDIR / (ALIAS + ".pass")
NS = "{http://schemas.android.com/apk/res/android}"


def run(*args):
    subprocess.run(args, check=True, cwd=PROJECT)


def dependency(tmp, name):
    filename = f"{name}-{VERSION}.aar"
    cache = WORK / "deps" / filename
    if cache.exists():
        data = cache.read_bytes()
    else:
        url = f"{MAVEN}/{name}/{VERSION}/{filename}"
        with urllib.request.urlopen(url, timeout=30) as response:
            data = response.read(1024 * 1024)
    if hashlib.sha256(data).hexdigest() != DEPS[name]:
        raise RuntimeError(f"Invalid checksum for {filename}")
    if not cache.exists():
        cache.parent.mkdir(parents=True, exist_ok=True)
        cache.write_bytes(data)
    jar = tmp / (name + ".jar")
    with zipfile.ZipFile(cache) as archive:
        jar.write_bytes(archive.read("classes.jar"))
    return jar


def init_signing():
    KEYDIR.mkdir(parents=True, exist_ok=True, mode=0o700)
    if KEY.exists() or PASSWORD.exists():
        raise FileExistsError("Signing material exists. Build without --init-signing.")
    with tempfile.TemporaryDirectory(dir=KEYDIR) as directory:
        key = Path(directory) / KEY.name
        password = Path(directory) / PASSWORD.name
        password.write_text(secrets.token_hex(32) + "\n", encoding="ascii")
        run("keytool", "-genkeypair", "-storetype", "PKCS12", "-keystore", key,
            "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "3072",
            "-validity", "10000", "-dname", "CN=IG Logger Guard Debug",
            "-storepass:file", password, "-keypass:file", password)
        os.link(password, PASSWORD)
        os.link(key, KEY)


def build(tmp):
    manifest = PROJECT / "AndroidManifest.xml"
    root = ET.parse(manifest).getroot()
    version = root.get(NS + "versionName")
    package = root.get("package")
    minimum = root.find("uses-sdk").get(NS + "minSdkVersion")
    target = root.find("uses-sdk").get(NS + "targetSdkVersion")
    api = dependency(tmp, "api")
    runtime = [dependency(tmp, name) for name in ("service", "interface")]
    generated = tmp / "generated"
    generated.mkdir()
    resources = tmp / "resources.zip"
    apk = tmp / "module.apk"
    run(TOOLS / "aapt2", "compile", "--dir", "res", "-o", resources)
    run(TOOLS / "aapt2", "link", "--manifest", manifest, "-I", ANDROID,
        "--min-sdk-version", minimum, "--target-sdk-version", target,
        "--java", generated, "-o", apk, resources)
    classes = tmp / "classes"
    classes.mkdir()
    run("javac", "--release", "8", "-encoding", "UTF-8", "-Xlint:all,-classfile,-options", "-Werror",
        "-cp", os.pathsep.join(map(str, (ANDROID, api, *runtime))), "-d", classes,
        *sorted(generated.rglob("*.java")), *sorted((PROJECT / "src").rglob("*.java")))
    run(TOOLS / "d8", "--debug", "--min-api", minimum, "--lib", ANDROID,
        "--classpath", api, "--output", tmp, *runtime, *sorted(classes.rglob("*.class")))
    metadata = ["META-INF/xposed/" + name
                for name in ("module.prop", "scope.list", "java_init.list")]
    with zipfile.ZipFile(apk, "a") as archive:
        archive.writestr(zipfile.ZipInfo("classes.dex"), (tmp / "classes.dex").read_bytes())
        for path in metadata:
            archive.writestr(zipfile.ZipInfo(path), (PROJECT / path).read_bytes())
    aligned = tmp / "aligned.apk"
    signed = tmp / "signed.apk"
    run(TOOLS / "zipalign", "-P", "16", "4", apk, aligned)
    run(TOOLS / "apksigner", "sign", "--ks", KEY, "--ks-key-alias", ALIAS,
        "--ks-pass", "file:" + str(PASSWORD), "--v1-signing-enabled", "false",
        "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
        "--v4-signing-enabled", "false", "--out", signed, aligned)
    run(TOOLS / "apksigner", "verify", "--verbose", "--print-certs", signed)
    run(TOOLS / "zipalign", "-c", "-P", "16", "4", signed)
    with zipfile.ZipFile(signed) as archive:
        if archive.testzip() or any(archive.read(p) != (PROJECT / p).read_bytes() for p in metadata):
            raise RuntimeError("Invalid module archive")
        if any(n.startswith("lib/") or n.startswith("classes2.") for n in archive.namelist()):
            raise RuntimeError("Unexpected executable in module")
    output = OUTPUT / f"IG_Logger_Guard_v{version}_{package}-debug.apk"
    signed.replace(output)
    print(hashlib.sha256(output.read_bytes()).hexdigest(), output)


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    parser.add_argument("--init-signing", action="store_true")
    args = parser.parse_args()
    for command in ("keytool", "javac", TOOLS / "aapt2", TOOLS / "d8",
                    TOOLS / "zipalign", TOOLS / "apksigner"):
        if not shutil.which(str(command)):
            raise FileNotFoundError(command)
    if not ANDROID.is_file():
        raise FileNotFoundError(ANDROID)
    if args.init_signing:
        init_signing()
    for path in (KEY, PASSWORD):
        if not path.is_file() or path.is_symlink() or path.stat().st_mode & 0o077:
            raise RuntimeError(f"Missing or insecure signing file: {path.name}")
    OUTPUT.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUTPUT) as tmp:
        build(Path(tmp))


if __name__ == "__main__":
    main()
