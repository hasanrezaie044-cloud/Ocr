"""Compile/run the actual pure Kotlin PDF placement helper (no Android SDK)."""
import json
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]


def main():
    out = ROOT / '.cache/pdf-row-layout'
    out.mkdir(parents=True, exist_ok=True)
    source = '''package ir.atieh.formocr.export
fun main() {
    var cases = 0
    for (height in listOf(14f, 17.12195f, 17.55f, 22f)) {
        for (row in 0 until 100) {
            val top = 94f + row * height
            for ((ft, fb) in listOf(-11f to 3f, -18f to 6f, -5f to 1f)) {
                val p = PdfRowLayout.place(top, height, ft, fb)
                check(p.textScale > 0f && p.textScale <= 1f)
                check(p.baseline + ft * p.textScale >= top + .999f)
                check(p.baseline + fb * p.textScale <= top + height - .999f)
                if (fb - ft <= height - 2f) check(p.textScale == 1f)
                cases++
            }
        }
    }
    for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
        for (pos in 0..3) {
            val args = floatArrayOf(0f, 14f, -8f, 2f)
            args[pos] = bad
            var rejected = false
            try { PdfRowLayout.place(args[0], args[1], args[2], args[3]) }
            catch (e: IllegalArgumentException) { rejected = true }
            check(rejected)
            cases++
        }
    }
    println("PDF_ROW_LAYOUT_OK cases=$cases")
}
'''
    (out / 'Main.kt').write_text(source)
    env = dict(os.environ)
    java_home = env.get('JAVA_HOME')
    if not java_home:
        import jdk4py
        java_home = str(jdk4py.JAVA_HOME)
    env['JAVA_HOME'] = java_home
    compiler = env.get('KOTLINC', str(ROOT / '.cache/kotlin-runtime/node_modules/kotlin-compiler/bin/kotlinc'))
    subprocess.run([compiler, str(ROOT / 'app/src/main/kotlin/ir/atieh/formocr/export/PdfRowLayout.kt'),
                    str(out / 'Main.kt'), '-include-runtime', '-d', str(out / 'check.jar')],
                   env=env, check=True)
    result = subprocess.run([str(Path(java_home) / 'bin/java'), '-jar', str(out / 'check.jar')],
                            capture_output=True, text=True, check=True)
    print(result.stdout)
    # Guard exporter wiring as well as the tested formula.
    exporter = (ROOT / 'app/src/main/kotlin/ir/atieh/formocr/export/Exporter.kt').read_text()
    assert 'PdfRowLayout.place(y, rowH, metrics.top, metrics.bottom)' in exporter
    assert 'y + rowH - 5f' not in exporter
    assert 'top + headerH - 6f' not in exporter
    report = ROOT / 'reports/grid-magic-review/pdf-layout-test.json'
    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text(json.dumps({'actual_kotlin_helper': result.stdout.strip(),
                                 'exporter_wiring_checks': 'passed',
                                 'android_instrumentation_run': False,
                                 'image_dimensions_changed': False}, indent=2) + '\n')


if __name__ == '__main__':
    main()
