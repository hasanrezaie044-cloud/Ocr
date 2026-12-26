"""User-authorized in-place update artifact, based only on approved version85 plus header fix."""
from pathlib import Path
import hashlib, json, os, shutil, subprocess, sys, xml.etree.ElementTree as ET
REPO = Path(__file__).resolve().parents[2]
BASE = REPO / 'validation/version85-header'
REF = 'd0b10ec0ef6ad41d42b90cd4937674c61a829b6a'
VARIANT = os.environ['VALIDATION_VARIANT']
assert VARIANT == 'fixed', 'Only approved fixed derivative may be packaged'
TEMP = Path(os.environ['RUNNER_TEMP'])
WORK = TEMP / (VARIANT + '-v90-scan-output-work')
OUT = TEMP / (VARIANT + '-v90-scan-output-evidence')
OUT.mkdir(exist_ok=True)
TEST = 'app/src/test/kotlin/ir/atieh/formocr/pipeline/AccountingPeriodRegressionTest.kt'
PINS = {'baseline-sha256.json':'c174a6b9fa354ac246033faad8ac7918c11bf33e765a576d095a53490f964bc1',
        'derived-sha256.json':'20307cfaa75859cc090aed3da6484e16ad6c94d50a712b6e67daa5e7e81ee96f'}
def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def save(n,v): (OUT/n).write_text(json.dumps(v,ensure_ascii=False,indent=2)+'\n')
def emit(title,v):
    text=json.dumps(v,ensure_ascii=False,separators=(',',':')).replace('%','%25').replace('\n','%0A').replace('\r','%0D')
    print('::notice title='+VARIANT+' '+title+'::'+text,flush=True)
def manifest(name):
    assert digest(BASE/name)==PINS[name], 'Changed manifest: '+name
    return json.loads((BASE/name).read_text())
ORIGINAL=manifest('baseline-sha256.json')
PARENT=manifest('derived-sha256.json')
GRID=REPO/'validation/version87-grid'
assert digest(GRID/'derived-sha256.json')=='9694ad0445e5c24d125475533b20c19265b8f3150bdd7e5f39dd160c90a7a497'
GRID_PARENT=json.loads((GRID/'derived-sha256.json').read_text())
PDF=REPO/'validation/version88-diagnostics'
assert digest(PDF/'derived-sha256.json')=='c7ebad00581eda37dea44a972b5d201428d935579996f8053e9cb2c7bfc86719'
PDF_PARENT=json.loads((PDF/'derived-sha256.json').read_text())
SCAN=REPO/'validation/version89-scan'
assert digest(SCAN/'derived-sha256.json')=='9d2f805a174bcc1581fe76d4f7c9588a12192b833f12e0d9fe526bcc74732beb'
SCAN_PARENT=json.loads((SCAN/'derived-sha256.json').read_text())
FINAL=REPO/'validation/version90-scan-output'
assert digest(FINAL/'derived-sha256.json')=='e96686bc708f1a6c67661621488d55a29488c6341bfb61c318832a1825667d56'
DERIVED=json.loads((FINAL/'derived-sha256.json').read_text())
# Version metadata changes only in the ephemeral build. Parent and overlay stay immutable.
import re
GRADLE = 'app/build.gradle.kts'
original_gradle=subprocess.check_output(['git','show',REF+':'+GRADLE],cwd=REPO)
assert hashlib.sha256(original_gradle).hexdigest()==ORIGINAL[GRADLE]
upgrade_gradle, n=re.subn(rb'versionCode = 85\b', b'versionCode = 90', original_gradle)
assert n==1
upgrade_gradle, n=re.subn(rb'versionName = "1\.20\.19"', b'versionName = "1.20.24"', upgrade_gradle)
assert n==1
EXPECTED=dict(DERIVED)
EXPECTED[GRADLE]=hashlib.sha256(upgrade_gradle).hexdigest()
TEST_OUTPUTS = {'eval/SCANNER-BENCHMARK.md', 'eval/corners.json'}
def verify(root, values=EXPECTED, exact=False, allow_test_outputs=False):
    ignored=TEST_OUTPUTS if allow_test_outputs and (OUT/'tests-result.json').exists() else set()
    bad=[n for n,h in values.items() if n not in ignored and (not (root/n).is_file() or digest(root/n)!=h)]
    assert not bad, 'Changed approved source: '+str(bad)
    if exact: assert set(values)=={str(p.relative_to(root)) for p in root.rglob('*') if p.is_file()}
    return len(values)
mode=sys.argv[1]
if mode=='prepare':
    assert not WORK.exists()
    archive=TEMP/(VARIANT+'-approved.tar')
    with archive.open('wb') as f: subprocess.run(['git','archive',REF],cwd=REPO,stdout=f,check=True)
    WORK.mkdir()
    subprocess.run(['tar','-xf',str(archive),'-C',str(WORK)],check=True)
    count=verify(WORK,ORIGINAL,True)
    overlay={str(p.relative_to(BASE/'source')):digest(p) for p in (BASE/'source').rglob('*') if p.is_file()}
    assert set(overlay)=={n for n,h in PARENT.items() if ORIGINAL.get(n)!=h}
    assert all(PARENT[n]==h for n,h in overlay.items())
    grid_overlay={str(p.relative_to(GRID/'source')):digest(p) for p in (GRID/'source').rglob('*') if p.is_file()}
    assert set(grid_overlay)=={n for n,h in GRID_PARENT.items() if PARENT.get(n)!=h}
    assert all(GRID_PARENT[n]==h for n,h in grid_overlay.items())
    pdf_overlay={str(p.relative_to(PDF/'source')):digest(p) for p in (PDF/'source').rglob('*') if p.is_file()}
    assert set(pdf_overlay)=={n for n,h in PDF_PARENT.items() if GRID_PARENT.get(n)!=h}
    assert all(PDF_PARENT[n]==h for n,h in pdf_overlay.items())
    scan_overlay={str(p.relative_to(SCAN/'source')):digest(p) for p in (SCAN/'source').rglob('*') if p.is_file()}
    assert set(scan_overlay)=={n for n,h in SCAN_PARENT.items() if PDF_PARENT.get(n)!=h}
    assert all(SCAN_PARENT[n]==h for n,h in scan_overlay.items())
    final_overlay={str(p.relative_to(FINAL/'source')):digest(p) for p in (FINAL/'source').rglob('*') if p.is_file()}
    assert set(final_overlay)=={n for n,h in DERIVED.items() if SCAN_PARENT.get(n)!=h}
    assert all(DERIVED[n]==h for n,h in final_overlay.items())
    subprocess.run(['python3',str(FINAL/'verify_wiring.py')],check=True)
    if VARIANT=='fixed': shutil.copytree(BASE/'source',WORK,dirs_exist_ok=True)
    else: shutil.copyfile(BASE/'source'/TEST,WORK/TEST)
    shutil.copytree(GRID/'source',WORK,dirs_exist_ok=True)
    shutil.copytree(PDF/'source',WORK,dirs_exist_ok=True)
    shutil.copytree(SCAN/'source',WORK,dirs_exist_ok=True)
    shutil.copytree(FINAL/'source',WORK,dirs_exist_ok=True)
    (WORK/GRADLE).write_bytes(upgrade_gradle)
    verify(WORK,exact=True)
    save('source-before.json',{'baseline':REF,'baseline_files':count,'work_files':len(EXPECTED),'variant':VARIANT,'manifest_pins':PINS,'test_sha256':digest(WORK/TEST),'upgrade_gradle_sha256':EXPECTED[GRADLE],'scope':'Approved85 plus unchanged 86/87/88 lineage and scanner presentation-only dewarp/save overlay; no OCR/model/schema change'})
    emit('source verified',{'baseline':REF,'files':len(EXPECTED)})
elif mode=='fixtures':
    verify(WORK)
    prep=TEMP/(VARIANT+'-v85-fixtures')
    (prep/'tools/bench').mkdir(parents=True)
    script=WORK/'tools/bench/prepare_images.py'
    shutil.copyfile(script,prep/'tools/bench/prepare_images.py')
    shutil.copytree(WORK/'samples',prep/'samples')
    result=subprocess.run(['python3','tools/bench/prepare_images.py'],cwd=prep,text=True,capture_output=True)
    (OUT/'fixture-preparation.log').write_text(result.stdout+result.stderr)
    assert result.returncode==0, result.stderr
    generated=prep/'app/src/test/resources/bench'
    assert generated.is_dir()
    shutil.copytree(generated,WORK/'app/src/test/resources/bench',dirs_exist_ok=True)
    (WORK/'eval').mkdir(exist_ok=True)
    data={'script_sha256':digest(script),'inputs':{str(p.relative_to(prep/'samples')):digest(p) for p in sorted((prep/'samples').rglob('*')) if p.is_file()},'generated':{str(p.relative_to(generated)):digest(p) for p in sorted(generated.rglob('*')) if p.is_file()},'Pillow':__import__('PIL').__version__,'scope':'Unchanged existing geometry fixtures; no training or independent OCR benchmark'}
    save('fixture-provenance.json',data)
    emit('fixture identities',{'script':data['script_sha256'],'inputs':hashlib.sha256(json.dumps(data['inputs'],sort_keys=True).encode()).hexdigest(),'generated':hashlib.sha256(json.dumps(data['generated'],sort_keys=True).encode()).hexdigest()})
    verify(WORK)
elif mode=='run':
    stage=sys.argv[2]
    verify(WORK, allow_test_outputs=stage in {'apk','instrument'})
    tasks={'compile':[':app:compileDebugKotlin'], 'tests':[':app:testDebugUnitTest',':DocumentScanner:testDebugUnitTest','--continue'], 'apk':[':app:assembleRelease'], 'instrument':[':app:compileDebugAndroidTestKotlin']}
    assert stage in tasks
    assert stage!='apk' or VARIANT=='fixed', 'Only corrected derivative authorized for update'
    cmd=['bash','gradlew','--no-daemon','--console=plain','--stacktrace']+tasks[stage]
    with (OUT/(stage+'.log')).open('w') as f:
        p=subprocess.Popen(cmd,cwd=WORK,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,errors='replace')
        for line in p.stdout: print(line,end='',flush=True);f.write(line)
        rc=p.wait()
    save(stage+'-result.json',{'command':cmd,'exit_code':rc})
    emit('stage outcome',{'stage':stage,'exit_code':rc})
    if rc:
        lines=(OUT/(stage+'.log')).read_text().splitlines()
        relevant=[]
        for i,line in enumerate(lines):
            if line.startswith('e: ') or '* What went wrong:' in line: relevant.extend(lines[i:i+10])
        emit('failure diagnostic','\n'.join(relevant)[:6000])
    sys.exit(rc)
elif mode=='finish':
    errors=[]
    try: verify(WORK, allow_test_outputs=True)
    except Exception as e: errors.append(str(e))
    suites=[]
    for p in sorted(WORK.rglob('TEST-*.xml')):
        if '/build/test-results/' not in str(p): continue
        r=ET.parse(p).getroot()
        item={'suite':r.get('name'),'tests':int(r.get('tests','0')),'failures':int(r.get('failures','0')),'errors':int(r.get('errors','0')),'skipped':int(r.get('skipped','0')),'failed_cases':[{'name':t.get('name'),'message':(t.find('failure') if t.find('failure') is not None else t.find('error')).get('message','')} for t in r.findall('testcase') if t.find('failure') is not None or t.find('error') is not None]}
        suites.append(item)
        if item['failed_cases'] or any(n in item['suite'] for n in ['AccountingPeriodRegressionTest','RuledColumnEvidenceTest','PrintedHeaderRolesTest','DiagnosticPdfPagesTest']): emit('test suite',item)
    totals={k:sum(s[k] for s in suites) for k in ['tests','failures','errors','skipped']}
    apks=[{'path':str(p.relative_to(WORK)),'bytes':p.stat().st_size,'sha256':digest(p)} for p in WORK.glob('app/build/outputs/apk/release/*.apk')]
    stages={n:json.loads((OUT/(n+'-result.json')).read_text()) if (OUT/(n+'-result.json')).exists() else {'exit_code':'NOT RUN'} for n in (['compile','tests','instrument','apk'] if VARIANT=='fixed' else ['compile','tests'])}
    summary={'variant':VARIANT,'baseline':REF,'stages':stages,'totals':totals,'source_errors':errors,'apks':apks,'device_execution':False,'Android_instrumentation':'COMPILED ONLY; NOT EXECUTED', 'scan_visual_quality':'NOT DEVICE VALIDATED','real_OCR_accuracy':'NOT MEASURED','release_install_push':'Signed Release APK artifact only; no GitHub Release, auto-push or install','new_version':'1.20.24 (90)','upgrade_gate':'signature and package equality with delivered version89 required separately'}
    summary['declared_test_generated_reports']={n:{'original_sha256':ORIGINAL[n], 'after_sha256':digest(WORK/n) if (WORK/n).exists() else None} for n in sorted(TEST_OUTPUTS)}
    save('junit-summary.json',suites);save('summary.json',summary)
    emit('result',summary)
    assert suites and totals['tests'] >= 676, 'Missing test results'
    assert totals['failures']==0 and totals['errors']==0 and totals['skipped']==0, totals
    assert not errors, errors
    assert all(x['exit_code']==0 for x in stages.values()), 'One or more stages failed; see exact results'
else: raise ValueError(mode)
