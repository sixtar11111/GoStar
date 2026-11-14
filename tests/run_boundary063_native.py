"""Exercise the installed release in isolated STAR profiles; no CFD or external APIs."""
from pathlib import Path
import argparse, hashlib, json, os, signal, subprocess, time, zipfile

def digest(path):
    h=hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda:stream.read(8*1024*1024),b''):h.update(block)
    return h.hexdigest()

def main():
    parser=argparse.ArgumentParser();parser.add_argument('output',type=Path);parser.add_argument('--case-copy',type=Path);args=parser.parse_args()
    source=Path(__file__).resolve().parents[1];root=args.output.resolve();root.mkdir(parents=True,exist_ok=True)
    if (root/'native-run.json').exists():raise SystemExit('Select a new native test output directory')
    star=Path(os.environ.get('STARCCM_HOME','/opt/Siemens/19.04.009-R8/STAR-CCM+19.04.009-R8'))
    jdk=Path(os.environ.get('STARCCM_JDK',str(star.parent/'jdk/linux-x86_64/jdk21.0.1')))
    nbm=source/'build/plugin/GoStar-0.6.3.nbm';profile=root/'profile';classes=root/'test-classes';classes.mkdir()
    with zipfile.ZipFile(nbm) as z:
        for name in z.namelist():
            if name.startswith('netbeans/') and not name.endswith('/'):
                p=profile/name[len('netbeans/'):];p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(z.read(name))
    jar=profile/'modules/local-starccm-assistant.jar';release_jar_hash=digest(jar)
    cp=str(jar)+':'+':'.join(str(star/'star/lib/java/platform'/p/'*') for p in ('lib','modules','modules/ext'))
    subprocess.run([str(jdk/'bin/javac'),'-proc:none','-encoding','UTF-8','-cp',cp,'-d',str(classes),*[str(source/'tests'/f) for f in ('EmptyBoundary063Native.java','EmptyBoundary063Case.java','EmptyBoundary063Readback.java')]],check=True)
    with zipfile.ZipFile(jar,'a',zipfile.ZIP_DEFLATED) as z:
        for p in classes.rglob('*.class'):z.write(p,p.relative_to(classes).as_posix())
    receipt={'nbm_sha256':digest(nbm),'release_jar_sha256':release_jar_hash,'test_classes_added_only_to_isolated_profile':True,'external_API_calls':0,'runs':[]}
    def record():(root/'native-run.json').write_text(json.dumps(receipt,indent=2)+'\n')
    def run(label,test_class,load=None):
        folder=root/label;folder.mkdir();macro=folder/'Boundary063Bootstrap.java'
        macro.write_text('''import star.common.*;import org.openide.modules.ModuleInfo;import org.openide.util.Lookup;import java.nio.file.*;
public class Boundary063Bootstrap extends StarMacro {public void execute(){Path dir=Path.of(System.getenv("GOSTAR_BOUNDARY063_OUTPUT"));try{ModuleInfo module=null;for(ModuleInfo m:Lookup.getDefault().lookupAll(ModuleInfo.class))if(m.getCodeNameBase().equals("local.starccm.assistant"))module=m;if(module==null||!module.isEnabled())throw new AssertionError("release module unavailable");Class<?> fixture=Class.forName("local.starccm.assistant."+System.getenv("GOSTAR_BOUNDARY063_CLASS"),true,module.getClassLoader());fixture.getMethod("run",Simulation.class,Path.class).invoke(null,getActiveSimulation(),dir);Files.writeString(dir.resolve("PASS.txt"),"PASS native release test");}catch(Throwable e){e.printStackTrace();try{while(e.getCause()!=null)e=e.getCause();Files.writeString(dir.resolve("FAILED.txt"),e.toString());}catch(Exception ignored){}}}}''')
        cmd=['/usr/bin/xvfb-run','-a','-s','-screen 0 1280x900x24',str(star/'star/bin/starccm+'),'-np','1','-noretry','-nbuserdir',str(profile)]
        cmd+=['-load',str(load)] if load else ['-new'];cmd+=['-macro',str(macro)]
        env=os.environ.copy();env.update({'GOSTAR_BOUNDARY063_OUTPUT':str(folder),'GOSTAR_BOUNDARY063_CLASS':test_class,'OMP_NUM_THREADS':'1','JAVA_TOOL_OPTIONS':'-XX:ActiveProcessorCount=2 -Djava.util.prefs.userRoot='+str(root/'prefs'),'PATH':'/usr/bin:/bin:'+env.get('PATH','')})
        row={'label':label,'started_utc':time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime())};receipt['runs'].append(row);record();p=None
        try:
            with (folder/'star.log').open('w') as log:
                p=subprocess.Popen(cmd,cwd=folder,env=env,stdout=log,stderr=subprocess.STDOUT,start_new_session=True);row['pid']=p.pid;record();print('START '+label,flush=True)
                end=time.monotonic()+300
                while time.monotonic()<end and p.poll() is None and not (folder/'PASS.txt').exists() and not (folder/'FAILED.txt').exists():time.sleep(.5)
                row['passed']=(folder/'PASS.txt').is_file();row['failure']=(folder/'FAILED.txt').read_text() if (folder/'FAILED.txt').is_file() else (None if row['passed'] else 'timeout or process exit')
        finally:
            if p:
                try:os.killpg(p.pid,signal.SIGTERM)
                except ProcessLookupError:pass
                try:p.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    try:os.killpg(p.pid,signal.SIGKILL)
                    except ProcessLookupError:pass
                    p.wait(timeout=10)
            row['finished_utc']=time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime());record()
        print(json.dumps(row),flush=True)
        if not row['passed']:raise SystemExit('Native test failed: '+str(folder))
        return folder
    run('fixture-half','EmptyBoundary063Native');run('fixture-full','EmptyBoundary063Native')
    if args.case_copy:
        receipt['case_input_sha256']=digest(args.case_copy);case=run('crm-copy','EmptyBoundary063Case',args.case_copy)
        saved=case/'test_6_cleaned.sim';receipt['saved_sim_sha256']=digest(saved);record();run('independent-reopen','EmptyBoundary063Readback',saved)
        if digest(saved)!=receipt['saved_sim_sha256'] or digest(args.case_copy)!=receipt['case_input_sha256']:raise SystemExit('Input/final file changed during read-only reopen')
    receipt['passed']=True;record();print('PASS boundary cleanup native acceptance',flush=True)

if __name__=='__main__':main()
