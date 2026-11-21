#!/usr/bin/env python3
"""Compatibility entry point for regenerating all Dorukhona icon assets.

The approved source artwork is brand/icon_source.jpg. Keep this old command
working for scripts and documentation, but route it to the single generator.
"""
from pathlib import Path
import runpy

ROOT = Path(__file__).resolve().parents[2]
runpy.run_path(str(ROOT / "tools/brand/make_icon.py"), run_name="__main__")
