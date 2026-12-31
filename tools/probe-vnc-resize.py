#!/usr/bin/env python3
"""Bounded localhost-only RFB ExtendedDesktopSize capability probe for CI."""

from __future__ import annotations

import importlib.util
import pathlib
import sys

_ASSET = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-vnc-resize.py"
_SPEC = importlib.util.spec_from_file_location("clydevibe_vnc_resize", _ASSET)
if _SPEC is None or _SPEC.loader is None:
    raise SystemExit("ClydeVibe VNC resize helper is missing")
_MODULE = importlib.util.module_from_spec(_SPEC)
sys.modules["clydevibe_vnc_resize"] = _MODULE
_SPEC.loader.exec_module(_MODULE)

# Re-export the production helper so existing probe tests keep one implementation.
globals().update({name: getattr(_MODULE, name) for name in dir(_MODULE) if not name.startswith("_")})

if __name__ == "__main__":
    sys.exit(_MODULE.main())
