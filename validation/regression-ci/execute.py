"""External orchestration for hash-verified baseline/derived candidates; no production root build or device use."""
from pathlib import Path
import hashlib,json,os,shutil,subprocess,sys,xml.etree.ElementTree as ET
REPO=Path(__file__).resolve().parents[2]
VARIANT=os.environ['VALIDATION_VARIANT']
assert VARIANT in {'a150','a156'}
BASE=REPO/'validation'/(VARIANT+'-ci')
EXPECTED={'a150':'2bf38b80b6129f7c3f205319890f6b0e3cea00bc4d674210298cdc1db5f10028','a156':'cc16c04544e8bba86b5116ae580b0979ada46d4159179883b8001b7870596ea4'}[VARIANT]
OUT=Path(os.environ['RUNNER_TEMP'])/(VARIANT+'-regression-evidence')
WORK=Path(os.environ['RUNNER_TEMP'])/(VARIANT+'-regression-work')
OUT.mkdir(exist_ok=True)
def digest(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def save(name,value):(OUT/name).write_text(json.dumps(value,indent=2)+'\n')
def verify(root,exact=False):
    manifest=json.loads((BASE/'source-sha256.json').read_text())
    assert digest(BASE/'source-sha256.json')==EXPECTED
    bad=[n for n,h in manifest.items() if not (root/n).is_file() or digest(root/n)!=h]
    assert not bad,'Source bytes changed: '+str(bad)
    if exact:assert set(manifest)=={str(p.relative_to(root)) for p in root.rglob('*') if p.is_file()}
    return len(manifest)
mode=sys.argv[1]
if mode=='prepare':
    count=verify(BASE/'source',True)
    assert not WORK.exists()
    shutil.copytree(BASE/'source',WORK)
    verify(WORK,True)
    save('source-before.json',{'files':count,'manifest':digest(BASE/'source-sha256.json'),'commit':os.environ.get('GITHUB_SHA'),'run_id':os.environ.get('GITHUB_RUN_ID'),'source':VARIANT+' verified nested source; not repository root','device_tests':False,'benchmark_inputs_prepared':False})
    print('Verified and copied',VARIANT,':',count,'files')
elif mode=='fixtures':
    verify(WORK)
    fixture_root=Path(os.environ['RUNNER_TEMP'])/(VARIANT+'-fixture-preparation')
    (fixture_root/'tools/bench').mkdir(parents=True)
    script=REPO/'tools/bench/prepare_images.py'
    shutil.copyfile(script,fixture_root/'tools/bench/prepare_images.py')
    (fixture_root/'samples').mkdir()
    inputs=[]
    for p in sorted((REPO/'samples').iterdir()):
        if p.is_file():
            shutil.copyfile(p,fixture_root/'samples'/p.name)
            inputs.append({'path':str(p.relative_to(REPO)),'sha256':digest(p),'bytes':p.stat().st_size})
    command=['python3',str(fixture_root/'tools/bench/prepare_images.py')]
    result=subprocess.run(command,cwd=fixture_root,capture_output=True,text=True)
    (OUT/'fixture-preparation.log').write_text(result.stdout+result.stderr)
    print(result.stdout,result.stderr,flush=True)
    assert result.returncode==0,'Fixture preparation failed'
    generated=fixture_root/'app/src/test/resources/bench'
    assert generated.is_dir()
    shutil.copytree(generated,WORK/'app/src/test/resources/bench')
    (WORK/'eval').mkdir(exist_ok=True)
    manifest={'input_commit':os.environ.get('GITHUB_SHA'),'script_sha256':digest(script),'Pillow_version':__import__('PIL').__version__,'inputs':inputs,'generated':[{'path':str(p.relative_to(generated)),'sha256':digest(p),'bytes':p.stat().st_size} for p in sorted(generated.rglob('*')) if p.is_file()],'scope':'Read-only existing repository samples; geometry fixtures only. Derivatives are not independent documents. No model training or tuning.'}
    save('fixture-provenance.json',manifest)
    verify(WORK)
    print('::notice title='+VARIANT.upper()+' fixture preparation::'+json.dumps({'input_files':len(inputs),'generated_files':len(manifest['generated']),'script_sha256':manifest['script_sha256'],'input_manifest_sha256':hashlib.sha256(json.dumps(inputs,sort_keys=True).encode()).hexdigest(),'generated_manifest_sha256':hashlib.sha256(json.dumps(manifest['generated'],sort_keys=True).encode()).hexdigest()}))
elif mode=='run':
    name=sys.argv[2];cmd=['bash','gradlew','--no-daemon','--console=plain','--stacktrace']+sys.argv[3:]
    verify(WORK)
    print(VARIANT.upper()+' stage:',name,'command:',cmd,flush=True)
    with (OUT/(name+'.log')).open('w') as log:
        log.write('command='+json.dumps(cmd)+'\n');log.flush()
        p=subprocess.Popen(cmd,cwd=WORK,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,errors='replace')
        for line in p.stdout:
            print(line,end='',flush=True);log.write(line)
        rc=p.wait()
    save(name+'-result.json',{'stage':name,'exit_code':rc,'command':cmd,'Android_device_execution':False})
    def annotation(message):
        return message.replace('%','%25').replace('\r','%0D').replace('\n','%0A')
    print('::notice title='+VARIANT.upper()+'  stage outcome::'+annotation(name+': exit_code='+str(rc)),flush=True)
    if rc:
        lines=(OUT/(name+'.log')).read_text().splitlines()
        selected=[]
        for index,line in enumerate(lines):
            if line.startswith('e: ') or '* What went wrong:' in line:
                selected.extend(lines[max(0,index-3):index+13])
        message='\n'.join(dict.fromkeys(selected))[:6500] or '\n'.join(lines[-20:])[:6500]
        print('::error title='+VARIANT.upper()+'  '+name+' diagnostic::'+annotation(message),flush=True)
    sys.exit(rc)
elif mode=='finish':
    errors=[]
    for root in [BASE/'source',WORK]:
        try:verify(root,root==BASE/'source')
        except Exception as error:errors.append(str(error))
    stages={}
    for name in ['gradle-version','kotlin-compile','unit-tests','instrumentation-compile','debug-assembly']:
        p=OUT/(name+'-result.json');stages[name]=json.loads(p.read_text()) if p.exists() else {'stage':name,'status':'NOT RUN / prior setup failure'}
    artifacts=[]
    for p in WORK.rglob('*') if WORK.exists() else []:
        if p.is_file() and ('/build/' in str(p)) and (p.suffix in {'.apk','.xml'}):
            artifacts.append({'path':str(p.relative_to(WORK)),'sha256':digest(p),'bytes':p.stat().st_size})
    suites=[]
    for p in WORK.rglob('TEST-*.xml') if WORK.exists() else []:
        try:
            root=ET.parse(p).getroot()
            suites.append({'path':str(p.relative_to(WORK)),'name':root.get('name'),'tests':root.get('tests'),'failures':root.get('failures'),'errors':root.get('errors'),'skipped':root.get('skipped'),'failed_cases':[{'class':n.get('classname'),'name':n.get('name'),'message':(n.find('failure').get('message') if n.find('failure') is not None else n.find('error').get('message'))} for n in root.findall('testcase') if n.find('failure') is not None or n.find('error') is not None]})
        except Exception as error:suites.append({'path':str(p),'parse_error':str(error)})
    save('artifact-sha256.json',artifacts);save('junit-summary.json',suites)
    def emit(title,value):
        message=json.dumps(value,separators=(',',':'),ensure_ascii=False)
        print('::notice title='+title+'::'+message.replace('%','%25').replace('\r','%0D').replace('\n','%0A'),flush=True)
    totals={key:sum(int(x.get(key) or 0) for x in suites if 'parse_error' not in x) for key in ['tests','failures','errors','skipped']}
    emit(VARIANT.upper()+' JUnit totals',totals)
    for suite in suites:
        if 'parse_error' in suite or suite.get('failed_cases'):
            emit(VARIANT.upper()+' JUnit failure',suite)
    for artifact in artifacts:
        if artifact['path'].endswith('.apk'):emit(VARIANT.upper()+' APK SHA256',artifact)

    summary={'stages':stages,'source_verification_errors':errors,'test_suites':len(suites),'APKs':[a for a in artifacts if a['path'].endswith('.apk')],'runtime_instrumentation':'NOT RUN','OCR_accuracy_benchmark':'NOT RUN; no predictions/baseline produced','publication':'No release, repository push, device install or training operation in this workflow'}
    save('summary.json',summary);print(json.dumps(summary,indent=2))
    compact={n:x.get('exit_code',x.get('status')) for n,x in stages.items()}
    compact['source_verification_errors']=errors
    print('::notice title='+VARIANT.upper()+'  final outcomes::'+json.dumps(compact,separators=(',',':')))
    if os.environ.get('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'],'a') as f:
            f.write('# '+VARIANT.upper()+' isolated regression build\n\n')
            for n,result in stages.items():f.write('- '+n+': '+str(result.get('exit_code',result.get('status')))+'\n')
            f.write('\nOCR benchmark and Android/device instrumentation: NOT RUN. Build success is not OCR accuracy evidence.\n')
    sys.exit(bool(errors) or any(x.get('exit_code')!=0 for x in stages.values()))
else:raise SystemExit('Unknown operation')
