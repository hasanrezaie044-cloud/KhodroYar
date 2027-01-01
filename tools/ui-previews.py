#!/usr/bin/env python3
"""Bounded synthetic-emulator previews for visual review via the GitHub checks API.

Full-resolution PNGs remain in the normal artifact. Only manual CI runs publish these
small WebP notices, so a reviewer can inspect native rendering when artifact-download
hosts are not reachable. No phone data is used by the emulator fixtures.
"""
from base64 import b64encode
from io import BytesIO
from pathlib import Path
import sys

from PIL import Image

root = Path(sys.argv[1])
required = {"38-qwen-approval-320-large-font", "39-ai-offline-chat-320", "40-assistant-settings-320", "41-ai-offline-greeting-320", "43-ai-options-real-task-count-320", "44-ai-mode-sheet-320", "46-ai-offline-unavailable-320"}
requested = sys.argv[2] if len(sys.argv) > 2 else None
for name in ("01-home-light-fa", "03-service-form", "04-calendar", "05-reports-summary", "06-report-donut", "07-settings", "08-toolkit", "20-home-line-timeline-right", "18-dashboard-bars", "19-home-dark-320-large-text", "21-reports-annual-statistics", "22-reports-recent-services", "23-report-table-320-large-text", "25-quick-entry-320-large-text", "26-quick-entry-review", "28-quick-fuel-dark-review", "29-maintenance-forecast", "31-financial-comparison", "32-automation-health", "debug-quick-edit-state", "36-count-first-320-large-font", "35b-isfahan-full-road-catalogue", "37-traffic-legacy-response-six-routes", "38-qwen-approval-320-large-font", "39-ai-offline-chat-320", "40-assistant-settings-320", "41-ai-offline-greeting-320", "43-ai-options-real-task-count-320", "44-ai-mode-sheet-320", "46-ai-offline-unavailable-320", "591-finance-purchases-scrolled", "591-finance-purchases-top", "591-maintenance-periodic-collapsed", "591-fuel-green-notebook", "591-maintenance-green-notebook", "591-insurance-green-booklets", "591-calendar-service-grid-delivered", "591-service-delivery-details", "r5-fuel-light", "r5-finance-light", "r5-loans-light", "r5-purchases-light", "r5-insurance-light", "r5-rates-light", "r5-traffic-light", "r5-fuel-dark", "r5-finance-dark", "r5-loans-dark", "r5-purchases-dark", "r5-insurance-dark", "r5-rates-dark", "r5-traffic-dark", "80-company-form", "80-company-pdf-page", "80-scan-archive", "80-scan-detail", "80-scan-data", "80-scan-reopened", "80-profile"):
    if len(sys.argv) > 2 and sys.argv[2] != name:
        continue
    path = next(root.rglob(f"{name}.png"), None)
    if path is None:
        if requested == name and name in required:
            raise SystemExit(f"Missing required native chat/model screenshot: {name}")
        continue
    with Image.open(path) as image:
        image = image.convert("RGB")
        image.thumbnail((480, 1000))
        encoded = ""
        for quality in (76, 65, 50, 35, 20):
            buffer = BytesIO()
            image.save(buffer, "WEBP", quality=quality, method=6)
            encoded = b64encode(buffer.getvalue()).decode("ascii")
            if len(encoded) <= 18_000:
                break
        if len(encoded) > 18_000 and requested == name and name in required:
            raise SystemExit(f"Could not encode required screenshot within annotation budget: {name}")
        if len(encoded) <= 18_000:
            # Check annotations retain at most 4096 message characters. Keep each
            # piece under 3100; at most six notices per image / forty-two per preview group.
            pieces = [encoded[i:i + 3000] for i in range(0, len(encoded), 3000)]
            for index, piece in enumerate(pieces, 1):
                print(f"::notice title=native-preview/{name}/{index}-of-{len(pieces)}::ORB2:{index}:{len(pieces)}:{piece}")
