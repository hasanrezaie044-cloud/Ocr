# tools/agents — the offline multi-agent workflow

Standard-library Python only. No API key, no subscription, no network.

```bash
python3 tools/agents/orchestrator.py                  # all agents
python3 tools/agents/orchestrator.py --stage ocr      # one agent
python3 tools/agents/orchestrator.py --build          # also assembleRelease (JDK required)
python3 tools/agents/orchestrator.py --json /tmp/a.json --report-dir /tmp/reports
python3 -m unittest discover -s tools/agents/tests -t .
```

| File | Purpose |
|---|---|
| `agentlib.py` | findings, stages, fallback execution, literal-stripping helper |
| `checks/analyst.py` | structure, duplication, dependencies, identity invariants |
| `checks/ocr_specialist.py` | models, offline guarantee, Persian normalisation parity, digits |
| `checks/ui_designer.py` | tokens, touch targets, icon labels, untranslated text |
| `checks/qa.py` | test inventory and execution (Kotlin + Python + self-tests) |
| `checks/security_reviewer.py` | secrets, exported components, release hardening |
| `checks/build_release.py` | SDK/AGP/Kotlin invariants, signing, CI gates, artifacts |
| `orchestrator.py` | pipeline, report rendering, exit codes |
| `tests/` | self-tests, including "a check that cannot fail is not a check" |

Exit codes: `0` all blocking agents passed, `1` a blocking agent found an error,
`2` the coordinator itself failed.

Reports land in `agents/reports/` (`latest.md` tracked, `run-*.json` ignored).
