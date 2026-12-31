#!/usr/bin/env python3
"""Bounded SYNTHETIC offline company-report evidence (7.2.0: no OCR service exists), never private text."""
import json
from pathlib import Path
import sys

path = Path(sys.argv[1])
if path.name != 'offline-report.json' or not path.is_file() or path.stat().st_size > 16384:
    raise SystemExit('Missing or oversized synthetic offline-report evidence')
evidence = json.loads(path.read_text())
assert evidence['environment'] == 'Synthetic report; offline page text, no OCR service; NOT recognition accuracy'
assert evidence['passed'] is True and evidence['rows'] == 5 and evidence['pages'] == 3 and evidence['network_requests'] == 0
assert evidence['online_controls_absent'] is True and evidence['local_reparse'] is True
assert evidence['days'] == ['1405/05/10', '1405/05/11'] and evidence['unchanged_app_services'] == 7
text = json.dumps(evidence, ensure_ascii=False).replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')
print('::notice title=Company comparison offline-text integration (synthetic, no OCR service)::' + text)
