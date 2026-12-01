"""Build the public GoStar ZIP from an explicit allowlist; no vendor docs or credentials."""
from __future__ import annotations
import argparse, hashlib, importlib.util, io, json, shutil, tempfile, zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('plugin_builder',ROOT/'plugin/build_plugin.py')
builder=importlib.util.module_from_spec(spec);spec.loader.exec_module(builder)
VERSION=builder.VERSION

def put(source:Path,target:Path):
    if not source.is_file() or source.is_symlink():raise ValueError('Missing/unsafe release input: '+str(source))
    target.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(source,target)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--nbm', type=Path, help='Package the exact NBM used for verification')
    parser.add_argument('--expected-sha256', help='SHA-256 captured from the verified NBM')
    args=parser.parse_args()
    if (args.nbm is None) != (args.expected_sha256 is None):
        parser.error('--nbm and --expected-sha256 must be supplied together')
    nbm=args.nbm or ROOT/f'build/plugin/GoStar-{VERSION}.nbm'
    if not nbm.is_file():raise SystemExit('Build first: python3 plugin/build_plugin.py')
    if nbm.is_symlink():raise SystemExit('Release NBM must not be a symlink')
    nbm_bytes=nbm.read_bytes()
    nbm_sha=hashlib.sha256(nbm_bytes).hexdigest()
    if args.expected_sha256 is not None and nbm_sha!=args.expected_sha256.lower():
        raise SystemExit(f'NBM SHA-256 mismatch: expected {args.expected_sha256}, got {nbm_sha}')
    nbm_name=f'GoStar-{VERSION}.nbm'
    with zipfile.ZipFile(io.BytesIO(nbm_bytes)) as outer,zipfile.ZipFile(io.BytesIO(outer.read('netbeans/modules/local-starccm-assistant.jar'))) as jar:
        version_line=f'OpenIDE-Module-Specification-Version: {VERSION}'.encode('ascii')
        if version_line not in jar.read('META-INF/MANIFEST.MF').splitlines():
            raise SystemExit(f'Release NBM must contain GoStar version {VERSION}')
        assert jar.read('local/starccm/assistant/installation.properties')==b'assistant.home=\n'
        assert not any('NativeSmoke' in p or 'Readback.class' in p for p in jar.namelist()),'Test classes must not ship'
    output=ROOT/'dist';output.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='gostar-package-') as temp:
        folder=Path(temp)/f'GoStar-{VERSION}'
        (folder/'plugin').mkdir(parents=True)
        (folder/'plugin'/nbm_name).write_bytes(nbm_bytes)
        for rel in ('README.md','README.zh-CN.md','RELEASE_NOTES.md','docs/INSTALL.md','docs/figures/chat-0615-reopened.png','docs/figures/la8-aircraft-shape.png','docs/figures/la8-aircraft-mesh.png','docs/figures/cessna-residual-history.png','docs/REPORTS.md','docs/VALIDATION_061.md','docs/VALIDATION_062.md','docs/VALIDATION_063.md','docs/VALIDATION_064.md','docs/VALIDATION_065.md','docs/VALIDATION_066.md','docs/VALIDATION_067.md','docs/VALIDATION_068.md','docs/VALIDATION_0611.md','docs/VALIDATION_0612.md','docs/VALIDATION_0614.md','docs/PLUGIN_TEST_GUIDE.zh-CN.md','docs/GoStar-0.6.15-User-Guide.zh-CN.pdf','docs/SECURITY_REVIEW_062.md'):
            put(ROOT/rel,folder/rel)
        for name in ('00-gostar-panel.png', '01-airfoil-cp.png', '02-crm-wall.png', '03-la8-pressure.png', '04-pptc-blades.png', '05-rotor-centres.png', '06-flying-wing.png', '07-stl-spinner.png','half-wing-skew.png','half-wing-mesh-section.png'):
            put(ROOT/'docs/figures'/name,folder/'docs/figures'/name)
        for name in ('starccm_skill_bridge.py','gostar_local_help.py'):
            put(ROOT/'scripts'/name,folder/'runtime/scripts'/name)
        for name in ('reports.md','external-flow.md','operations.md'):
            put(ROOT/'runtime/knowledge'/name,folder/'runtime/knowledge'/name)
        put(ROOT/'packaging/verify_package.py',folder/'verify_package.py')
        files=sorted(p for p in folder.rglob('*') if p.is_file())
        manifest={'package':'GoStar','version':VERSION,'api_baseline':'2406.0001 / 19.04.009-R8','vendor_documentation':'not redistributed; optional local installed help','sha256':{p.relative_to(folder).as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in files}}
        (folder/'MANIFEST.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        archive=output/f'GoStar-{VERSION}.zip'
        with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=9) as z:
            for p in sorted(folder.rglob('*')):
                if p.is_file():
                    info=zipfile.ZipInfo((Path(folder.name)/p.relative_to(folder)).as_posix(),date_time=(2026,11,13,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;info.external_attr=0o100644<<16;z.writestr(info,p.read_bytes())
    (output/nbm_name).write_bytes(nbm_bytes)
    (output/'SHA256SUMS.txt').write_text(hashlib.sha256(archive.read_bytes()).hexdigest()+'  '+archive.name+'\n'+nbm_sha+'  '+nbm_name+'\n',encoding='ascii')
    print(f'PACKAGE_BUILT {archive} bytes={archive.stat().st_size}')
if __name__=='__main__':main()
