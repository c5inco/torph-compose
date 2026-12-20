"""Run paired Pioneer trials. Keep answers and private logs outside the skill."""

import argparse
import json
import re
import shutil
import subprocess
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
ARMS = ('baseline', 'with-skill')
FORMAT = ('\n\nPut the main implementation and imports in one fenced kotlin block that compiles as a '
          'standalone .kt file. Put any Gradle setup, usage snippets or tests in separate blocks after it.')
NOTICE = '\n\nProject documentation is available at evals/files/README.md.'


def prepare(out, cases):
    skill = out / HERE.parent.name
    shutil.copytree(HERE.parent, skill, ignore=shutil.ignore_patterns('evals'))
    files = skill / 'evals/files'
    files.mkdir(parents=True)
    shutil.copyfile(ROOT / 'README.md', files / 'README.md')
    suite = skill / 'evals/evals.json'
    entries = [dict(case, files=['evals/files/README.md'], prompt=case['prompt'] + FORMAT + NOTICE)
               for case in cases]
    suite.write_text(json.dumps(dict(skill_name=skill.name, evals=entries)))
    with (out / 'prepare.log').open('w') as log:
        subprocess.run(['pioneer', 'eval', 'prepare', '--skill', skill, '--evals', suite,
                        '--output', out / 'trial'], check=True, stdout=log)


def invoke(run, stem, model, options, prompt):
    command = ['pioneer', 'eval', 'run', '--run-dir', run, '--network', 'public',
               '--timeout-ms', '300000', '--stdout-file', stem.with_suffix('.jsonl'),
               '--stderr-file', stem.with_suffix('.err'), '--', 'pi', '--model', model,
               '--mode', 'json', '--no-session', *options, '-p', prompt]
    with stem.with_suffix('.status').open('w') as status:
        result = subprocess.run(command, stdout=status)
    if result.returncode:
        raise RuntimeError(f'{stem}: Pioneer exited {result.returncode}')
    tokens = 0
    reads = {}
    successful = []
    reply = {}
    with stem.with_suffix('.jsonl').open() as stream:
        for line in stream:
            event = json.loads(line)
            if event['type'] == 'message_end' and event['message']['role'] == 'assistant':
                tokens += event['message']['usage']['totalTokens']
            if event['type'] == 'tool_execution_start' and event['toolName'] == 'read':
                reads[event['toolCallId']] = Path(event['args']['path']).name
            if event['type'] == 'tool_execution_end' and event['toolName'] == 'read' and not event['isError']:
                successful.append(reads[event['toolCallId']])
            if event['type'] == 'agent_end':
                reply = event['messages'][-1]
    answer = '\n'.join(part['text'] for part in reply.get('content', []) if part['type'] == 'text')
    if reply.get('stopReason') != 'stop' or not answer.strip():
        raise RuntimeError(f'{stem}: incomplete answer')
    stem.with_suffix('.md').write_text(answer)
    return dict(tokens=tokens, reads=successful)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--model', required=True)
    parser.add_argument('--jobs', type=int, default=4)
    suite = json.loads((HERE / 'evals.json').read_text())
    cases = {case['id']: case for case in suite['evals']}
    parser.add_argument('--cases', nargs='+', type=int, choices=cases, default=list(cases))
    args = parser.parse_args()
    out = args.output.resolve()
    if HERE.parent in out.parents or len(set(args.cases)) != len(args.cases) or args.jobs < 1:
        parser.error('Use an output outside the skill, unique case IDs and a positive job count')
    version = re.search(r'^VERSION_NAME=(\S+)', (ROOT / 'gradle.properties').read_text(), re.M)[1]
    out.mkdir(mode=0o700, parents=True)
    prepare(out, [cases[i] for i in args.cases])

    def trial(pair):
        i, arm = pair
        run = out / 'trial/actor-runs' / f'eval-{i}' / arm
        prompt = json.loads((run / 'case.json').read_text())['prompt']
        options = ['--no-skills'] if arm == 'baseline' else ['--skill', f'./skills/{HERE.parent.name}']
        stats = invoke(run, out / f'{i}-{arm}', args.model, options + ['--tools', 'read'], prompt)
        print(i, arm, stats, flush=True)
        return dict(id=i, arm=arm, **stats)

    with ThreadPoolExecutor(args.jobs) as pool:
        results = list(pool.map(trial, [(i, arm) for i in args.cases for arm in ARMS]))
    report = dict(model=args.model, version=version, results=results)
    (out / 'results.json').write_text(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
