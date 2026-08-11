#!/usr/bin/env python3
#
# Copyright (C) 2026 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#
"""Unit tests for webapp-template-builder.py."""

import importlib
import os
import tempfile
import unittest
import zipfile

builder = importlib.import_module('webapp-template-builder')


class WebAppTemplateBuilderTest(unittest.TestCase):

  def setUp(self):
    self.temp_dir = self.enterContext(tempfile.TemporaryDirectory())

  def _create_file(self, rel_path: str, content: bytes = b'data') -> str:
    full_path = os.path.join(self.temp_dir, rel_path)
    os.makedirs(os.path.dirname(full_path), exist_ok=True)
    with open(full_path, 'wb') as f:
      f.write(content)
    return full_path

  def _create_apk(
      self, rel_path: str, dex_content: bytes = b'dex_bytes'
  ) -> str:
    full_path = os.path.join(self.temp_dir, rel_path)
    os.makedirs(os.path.dirname(full_path), exist_ok=True)
    with zipfile.ZipFile(full_path, 'w') as z:
      z.writestr('classes.dex', dex_content)
    return full_path

  def test_bundle_creation_preserves_files_and_contents(self):
    manifest = self._create_file('AndroidManifest.xml.mustache', b'<manifest/>')
    colors = self._create_file('colors.xml.mustache', b'<resources/>')
    launcher = self._create_file(
        'ic_launcher.xml.mustache', b'<adaptive-icon/>'
    )
    res_ids = self._create_file('res-ids.txt', b'stable_res_ids')
    strings = self._create_file('pkg/res/values/strings.xml', b'<strings/>')
    apk = self._create_apk('WebAppTemplate.apk', b'dex_bytes')
    out_zip = os.path.join(self.temp_dir, 'webapp-template.zip')

    builder.main([
        'webapp-template-builder.py',
        out_zip,
        manifest,
        colors,
        launcher,
        apk,
        res_ids,
        strings,
    ])

    expected_files = {
        'AndroidManifest.xml.mustache': b'<manifest/>',
        'colors.xml.mustache': b'<resources/>',
        'ic_launcher.xml.mustache': b'<adaptive-icon/>',
        'res-ids.txt': b'stable_res_ids',
        'classes.dex': b'dex_bytes',
        'res/values/strings.xml': b'<strings/>',
    }

    with zipfile.ZipFile(out_zip, 'r') as z:
      self.assertEqual(z.namelist(), list(expected_files.keys()))
      for arcname, expected_content in expected_files.items():
        with self.subTest(file=arcname):
          self.assertEqual(z.read(arcname), expected_content)


if __name__ == '__main__':
  unittest.main(verbosity=2)
