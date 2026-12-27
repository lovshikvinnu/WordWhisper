# Third-Party Notices

This file lists third-party software, models, and datasets used or downloaded by WordWhisper.
These third-party components retain their own separate licenses and are **not** governed by
WordWhisper's [LICENSE](LICENSE) (PolyForm Noncommercial 1.0.0).

---

## 1. Offline English Dictionary (`offline_dict.db`, downloaded locally — not committed)

Generated locally by `scripts/build_offline_dict.py` from the `oewn` subset only of
[CloudBytes-Academy/English-Dictionary-Open-Source](https://github.com/CloudBytes-Academy/English-Dictionary-Open-Source)
(`v2.1.1`), adapted from **Open English WordNet 2025+** under the
[Creative Commons Attribution 4.0 International License (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/).

Citation:
> John P. McCrae, Alexandre Rademaker, Francis Bond, Ewa Rudnicka and Christiane Fellbaum (2019).
> *English WordNet 2019 – An Open-Source WordNet for English*. In *Proceedings of the 10th Global WordNet
> Conference – GWC 2019*, Wrocław.

*(Note: `source = 'webster1913'` rows are filtered out by `scripts/build_offline_dict.py` and are not included in `offline_dict.db`.)*

### WordNet 3.1 License Notice

```text
This software and database is being provided to you, the LICENSEE, by
the Open English Wordnet team under the Creative Commons Attribution 4.0
International License (CC-BY 4.0).

Open English Wordnet 2023 Copyright 2023 by the Open English Wordnet team.

Permission to use, copy, modify and distribute this software and
database and its documentation for any purpose and without fee or
royalty is hereby granted, provided that you agree to comply with
the following copyright notice and statements, including the disclaimer,
and that the same appear on ALL copies of the software, database and
documentation, including modifications that you make for internal
use or for distribution.

WordNet 3.1 Copyright 2011 by Princeton University.  All rights reserved.

THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES, EXPRESS OR
IMPLIED.  BY WAY OF EXAMPLE, BUT NOT LIMITATION, PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES OF MERCHANTABILITY OR
FITNESS FOR ANY PARTICULAR PURPOSE OR THAT THE USE OF THE LICENSED
SOFTWARE, DATABASE OR DOCUMENTATION WILL NOT INFRINGE ANY THIRD PARTY
PATENTS, COPYRIGHTS, TRADEMARKS OR OTHER RIGHTS.

The name of Princeton University or Princeton may not be used in
advertising or publicity pertaining to distribution of the software
and/or database.  Title to copyright in this software, database and
any associated documentation shall at all times remain with
Princeton University and LICENSEE agrees to preserve same.
```

---

## 2. Offline Wordlist (`app/src/main/assets/wordlist_en.txt`, committed)

Constructed from two sources:

### A. Frequency Ranking — `hermitdave/FrequencyWords` (`en_50k.txt`)
Source: <https://github.com/hermitdave/FrequencyWords>

```text
MIT License

Copyright (c) 2016 Hermit Dave

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY OR
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### B. Dictionary Words — `enable1.txt` (via `dolph/dictionary`)
Source: <https://github.com/dolph/dictionary>

- `enable1` (Enhanced North American Benchmark Lexicon) is historically released into the public domain.
- **Manual verification note:** The `dolph/dictionary` GitHub repository does not include a repository `LICENSE` file or explicit rights statement for `enable1.txt`. Verify upstream provenance if you require formal legal documentation before distributing derivative datasets.

---

## 3. Offline Speech Engine & Models (`sherpa-onnx` AAR cached by Gradle; models downloaded locally — not committed)

### A. `k2-fsa/sherpa-onnx` (`v2.0.4` Android AAR)
- Source: <https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4>
- License: **Apache License 2.0** (<https://www.apache.org/licenses/LICENSE-2.0>)
- **Manual verification note:** The prebuilt `sherpa-onnx-2.0.4.aar` bundles native shared libraries including `libonnxruntime.so`. If you redistribute built APKs, confirm and include any required upstream notices for the exact bundled ONNX Runtime version and transitive native components inside the AAR.

### B. Default ASR Model — NVIDIA `parakeet-tdt_ctc-110m` (`int8` export via `k2-fsa/sherpa-onnx`)
- Upstream model: [nvidia/parakeet-tdt_ctc-110m](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m)
- Jointly developed by **NVIDIA NeMo** and **Suno.ai** teams.
- Quantized ONNX release artifact: `sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2` from `k2-fsa/sherpa-onnx` `asr-models`.
- License (per upstream Hugging Face model card): **[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)**
- **Manual verification note:** The quantized `.int8.onnx` export is hosted by `k2-fsa/sherpa-onnx`; verify any additional packaging notices or conversion changes if redistributing the model binary inside a release APK.

### C. Optional Fallback ASR Models — OpenAI Whisper (`tiny.en`, `base.en`, `int8` exports via `k2-fsa/sherpa-onnx`)
- Upstream repository: <https://github.com/openai/whisper>
- Quantized ONNX release artifacts: `sherpa-onnx-whisper-tiny.en.tar.bz2` / `sherpa-onnx-whisper-base.en.tar.bz2` from `k2-fsa/sherpa-onnx` `asr-models`.

```text
MIT License

Copyright (c) 2022 OpenAI

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY OR
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### D. Voice Activity Detection — Silero VAD (`silero_vad.onnx`)
- Upstream repository: <https://github.com/snakers4/silero-vad>
- Upstream repository license:

```text
MIT License

Copyright (c) 2020-present Silero Team

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY OR
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

- **Manual verification note:** The `silero_vad.onnx` downloaded by `scripts/download_models.ps1` from `k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx` (`643,854` bytes, updated `2025-07-11`, local SHA-256 `9E2449E1087496D8D4CABA907F23E0BD3F78D91FA552479BB9C23AC09CBB1FD6`) does **not** match the byte size of upstream `snakers4/silero-vad` `v4.0` (`1,807,522` bytes) or `v5.1.2` (`2,327,524` bytes). It appears to be a re-exported or repackaged build hosted by `k2-fsa/sherpa-onnx`. Confirm its exact upstream tag/provenance before redistributing bundled binaries.

---

## 4. Online Dictionary API (External Service — Not Bundled)

- **Free Dictionary API**: <https://dictionaryapi.dev/> (`https://api.dictionaryapi.dev/api/v2/entries/en/{word}`)
- Accessed optionally over HTTPS as a keyless external service when Android reports a validated internet connection. Its server codebase is **not** bundled or linked into WordWhisper.

---

## 5. Runtime & Test Dependencies (Verified from Maven POMs / `gradle/libs.versions.toml`)

| Component | Version | Verified License |
| --- | --- | --- |
| AndroidX Core KTX (`androidx.core:core-ktx`) | `1.15.0` | Apache License 2.0 |
| AndroidX Activity Compose (`androidx.activity:activity-compose`) | `1.10.1` | Apache License 2.0 |
| AndroidX Lifecycle (`androidx.lifecycle:*`) | `2.8.7` | Apache License 2.0 |
| Jetpack Compose BOM (`androidx.compose:compose-bom`) | `2025.02.00` | Apache License 2.0 |
| AndroidX Navigation Compose (`androidx.navigation:navigation-compose`) | `2.8.8` | Apache License 2.0 |
| AndroidX Room (`androidx.room:*`) | `2.7.0` | Apache License 2.0 |
| OkHttp (`com.squareup.okhttp3:okhttp`) | `4.12.0` | Apache License 2.0 |
| `kotlinx.serialization` JSON (`org.jetbrains.kotlinx:kotlinx-serialization-json`) | `1.8.0` | Apache License 2.0 |
| `kotlinx.coroutines` Android (`org.jetbrains.kotlinx:kotlinx-coroutines-android`) | `1.10.1` | Apache License 2.0 |
| `sherpa-onnx` Android AAR (`com.k2fsa:sherpa-onnx`) | `2.0.4` | Apache License 2.0 |
| JUnit (`junit:junit`, test only) | `4.13.2` | Eclipse Public License 1.0 |

*Manual verification note:* Transitive dependencies (including OkHttp `mockwebserver` test dependency, KSP compiler plugin, and Material Icons Extended) were not individually audited in this pass beyond their parent project licensing.
