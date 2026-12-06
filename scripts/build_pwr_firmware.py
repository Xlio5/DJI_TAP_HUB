#!/usr/bin/env python3
"""Build PF6 release from explicit verified images. Run as root in Linux/WSL."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import zlib


def run(*args):
    subprocess.run([str(a) for a in args], check=True)


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ('base-rootfs', 'base-spi', 'base-dtb', 'toolchain', 'out'):
        p.add_argument('--' + name, required=True, type=Path)
    p.add_argument('--source-commit', required=True)
    p.add_argument('--version', default='1.6.91-pwr-en')
    a = p.parse_args()
    if not a.version or any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-_' for c in a.version):
        p.error('version must contain only letters, digits, dot, dash or underscore')
    if os.geteuid() != 0:
        p.error('Run as root to preserve rootfs ownership and device nodes')
    repo = Path(__file__).resolve().parents[1]
    out = a.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    work = Path(tempfile.mkdtemp(prefix='tun-pwr-release-', dir=str(out.parent)))
    print('Build workspace:', work, flush=True)
    build = work / 'build'
    run('cmake', '-S', repo / 'ubuntu', '-B', build,
        '-DCMAKE_SYSTEM_NAME=Linux', '-DCMAKE_SYSTEM_PROCESSOR=armv7',
        '-DCMAKE_C_COMPILER=' + str(a.toolchain / 'arm-buildroot-linux-gnueabihf-gcc'),
        '-DCMAKE_CXX_COMPILER=' + str(a.toolchain / 'arm-buildroot-linux-gnueabihf-g++'),
        '-DCMAKE_BUILD_TYPE=Release', '-DCMAKE_C_FLAGS_RELEASE=-Os -DNDEBUG',
        '-DCMAKE_CXX_FLAGS_RELEASE=-Os -DNDEBUG')
    targets = ('web_server', 'usb_tund', 'dji_rc', 'v3s_adb_rc')
    run('cmake', '--build', build, '--target', *targets, '-j4')
    root = work / 'rootfs'
    run('unsquashfs', '-no-progress', '-d', root, a.base_rootfs)
    baseline = {}
    for rel in ('etc/inittab', 'etc/init.d/S99tun_nat_hub', 'usr/local/bin/setup_v3s.sh'):
        baseline[rel] = digest(root / rel)
    assert b'172.20.10.3' in (root / 'usr/local/bin/setup_v3s.sh').read_bytes()
    for name in targets:
        run(a.toolchain / 'arm-buildroot-linux-gnueabihf-strip', build / name)
        shutil.copy2(build / name, root / 'usr/local/bin' / name)
        os.chmod(root / 'usr/local/bin' / name, 0o755)
    raw = out / 'rootfs.raw.squashfs'
    run('mksquashfs', root, raw, '-comp', 'xz', '-b', '131072', '-noappend', '-no-progress')
    data = raw.read_bytes()
    footer = b'TUN_NAT_HUB' + struct.pack('<I', zlib.crc32(data) & 0xffffffff)
    sq = out / ('rootfs_v' + a.version + '.squashfs')
    sq.write_bytes(data + footer)
    raw.unlink()
    # Modify the known PG2 release DTB, preserving every other board setting.
    dtb = out / 'sun8i-v3s-licheepi-zero-dock-pwr-en.dtb'
    shutil.copy2(a.base_dtb, dtb)
    run('fdtput', '-d', dtb, '/soc/phy@1c19400', 'usb0_id_det-gpios')
    def prop(node, name):
        return subprocess.check_output(['fdtget', str(dtb), node, name], text=True).strip()
    assert prop('/soc/mmc@1c10000', 'status') == 'disabled'
    assert prop('/soc/usb@1c19000', 'dr_mode') == 'peripheral'
    props = subprocess.check_output(['fdtget', '-p', str(dtb), '/soc/phy@1c19400'], text=True)
    assert 'usb0_id_det-gpios' not in props
    original = a.base_spi.read_bytes()
    assert len(original) == 16 * 1024 * 1024
    assert b'4576k(rootfs_a)' in original[:0x100000]
    image = bytearray(original)
    # Partition sizes come from bootargs, not the rounded offsets in old docs.
    start_a = 0x710000
    start_b = start_a + 4576 * 1024  # 0xB88000
    assert len(dtb.read_bytes()) <= 0x10000
    assert len(sq.read_bytes()) <= min(start_b - start_a, len(image) - start_b)
    image[0x100000:0x110000] = b'\xff' * 0x10000
    image[0x100000:0x100000 + dtb.stat().st_size] = dtb.read_bytes()
    image[start_a:] = b'\xff' * (len(image) - start_a)
    for start in (start_a, start_b):
        image[start:start + sq.stat().st_size] = sq.read_bytes()
    image[0xFC000:0xFC006] = bytes((0xff, 0xff, 0xff, 0xff, 0xff, 0))
    # New full-image installation starts with default settings, including manual power.
    image[0xFD000:0x100000] = b'\xff' * 0x3000
    full = out / ('spi_image_v' + a.version + '_16MB.bin')
    full.write_bytes(image)
    assert len(image) == len(original)
    assert image[0x110000:start_a] == original[0x110000:start_a]
    assert image[:0xFC000] == original[:0xFC000]
    for start in (start_a, start_b):
        assert image[start:start + sq.stat().st_size] == sq.read_bytes()
    check = work / 'readback'
    run('unsquashfs', '-no-progress', '-d', check, sq)
    for name in targets:
        assert digest(build / name) == digest(check / 'usr/local/bin' / name)
    for rel, expected in baseline.items():
        assert digest(check / rel) == expected
    manifest = {
        'version': a.version,
        'source_commit': a.source_commit,
        'source_sha256': {str(f.relative_to(repo)): digest(f) for f in sorted((repo / 'ubuntu/src').glob('*')) if f.is_file()},
        'base_rootfs_sha256': digest(a.base_rootfs),
        'base_spi_sha256': digest(a.base_spi), 'base_dtb_sha256': digest(a.base_dtb),
        'rootfs_a_offset': hex(start_a), 'rootfs_b_offset': hex(start_b),
        'rootfs_footer': 'TUN_NAT_HUB (11 bytes) + little-endian CRC32 (4 bytes)',
        'defaults': 'manual power, configuration reset; no device flashing performed',
        'preserved': baseline,
        'files': {f.name: {'bytes': f.stat().st_size, 'sha256': digest(f)} for f in out.iterdir() if f.is_file()},
    }
    (out / 'manifest.json').write_text(json.dumps(manifest, indent=2) + '\n')
    print(json.dumps(manifest, indent=2), flush=True)


if __name__ == '__main__':
    main()
