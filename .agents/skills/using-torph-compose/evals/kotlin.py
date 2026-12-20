"""Compile the main Kotlin example in isolation. Never run the resulting classes."""

import os
import re
import shutil
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory

from run import ROOT

ANDROID_CASES = {1, 2, 3, 5, 6}


def prepare_compilers(version, cases):
    tasks = [':desktop-demo:prepareSkillCompiler']
    if ANDROID_CASES.intersection(cases):
        tasks.append(':demo:prepareSkillClasspath')
    if shutil.which('atc'):
        command = ['atc', 'exec', 'gradle', 'tasks', *tasks, '--brief']
    elif shutil.which('build-brief'):
        command = ['build-brief', *tasks]
    else:
        command = ['./gradlew', *tasks]
    subprocess.run(command, cwd=ROOT, check=True)
    base = ROOT / 'desktop-demo/build/skill-compiler'
    library = base / 'library'
    if not (library / f'torph-compose-desktop-{version}.jar').is_file():
        raise RuntimeError(f'Check out Torph {version} before grading this run')
    plugin, = (base / 'plugin').glob('*.jar')
    # Gradle supplies JVM project dependencies as class directories as well as jars.
    classpath = os.pathsep.join(map(str, [library, *sorted(library.glob('*.jar'))]))
    compiler = ['java', '-cp', str(base / 'compiler/*'), 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
                '-no-reflect', '-no-stdlib', '-jvm-target', '17', f'-Xplugin={plugin}', '-classpath']
    compilers = {'desktop': [*compiler, classpath]}
    if ANDROID_CASES.intersection(cases):
        compilers['android'] = [*compiler, (ROOT / 'demo/build/skill-classpath.txt').read_text()]
    probe = '''import androidx.compose.runtime.Composable
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.rows
@Composable fun probe() = TextMorph(text = "ok", plugins = listOf(rows()))
'''
    for platform, command in compilers.items():
        source = probe
        if platform == 'android':
            source += '@Composable fun view() = androidx.compose.material3.Text(android.os.Build.MODEL)\n'
        error = compile_source(command, source)
        if error:
            raise RuntimeError(f'{platform} compiler setup failed: {error}')
    return compilers


def compile_source(compiler, source):
    with TemporaryDirectory() as work:
        Path(work, 'Answer.kt').write_text(source)
        result = subprocess.run([*compiler, '-d', 'classes', 'Answer.kt'], cwd=work,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=120)
        if result.returncode == 1 and 'Answer.kt:' in result.stdout:
            return result.stdout
        if result.returncode:
            raise RuntimeError(f'Compiler exited {result.returncode}: {result.stdout}')
        if not list(Path(work, 'classes').rglob('*.class')):
            return 'No Kotlin classes generated'


def check_answer(out, row, compilers):
    name = f"{row['id']}-{row['arm']}"
    answer = (out / f'{name}.md').read_text()
    blocks = re.findall(r'^```(?:kotlin|kt)?[ \t]*\n(.*?)^```[ \t]*$', answer, re.M | re.S | re.I)
    # Ignore Gradle setup before the example and usage/test fragments after it.
    source = next((block for block in blocks if re.search(r'^\s*import\s+', block, re.M)), None)
    platform = 'android' if row['id'] in ANDROID_CASES else 'desktop'
    error = compile_source(compilers[platform], source) if source else 'Missing fenced Kotlin example with imports'
    row['compiled'] = error is None
    if error:
        log = out / f'{name}.compiler.log'
        log.write_text(error)
        row['checks'].append(f'Kotlin compilation failed: see {log.name}')
    else:
        row['checks'].append(None)
