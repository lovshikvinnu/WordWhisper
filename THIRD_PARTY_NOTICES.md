# Third-Party Notices

## Offline English Dictionary (`offline_dict.db`)

Generated locally by `scripts/build_offline_dict.py` from the `oewn` subset of
[CloudBytes-Academy/English-Dictionary-Open-Source](https://github.com/CloudBytes-Academy/English-Dictionary-Open-Source)
(`v2.1.1`), adapted from **Open English WordNet 2025+** under the
[Creative Commons Attribution 4.0 International License (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/).

Citation:
> John P. McCrae, Alexandre Rademaker, Francis Bond, Ewa Rudnicka and Christiane Fellbaum (2019).
> *English WordNet 2019 – An Open-Source WordNet for English*. In Proceedings of the 10th Global WordNet
> Conference – GWC 2019, Wrocław.

### WordNet 3.1 License Notice

```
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

WordNet 3.1 Copyright 2011 by Princeton University. All rights reserved.

THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES, EXPRESS OR
IMPLIED. BY OF EXAMPLE, BUT NOT LIMITATION, PRINCETON UNIVERSITY MAKES
NO REPRESENTATIONS OR WARRANTIES OF MERCHANTABILITY OR FITNESS FOR ANY
PARTICULAR PURPOSE OR THAT THE USE OF THE LICENSED SOFTWARE, DATABASE OR
DOCUMENTATION WILL NOT INFRINGE ANY THIRD PARTY PATENTS, COPYRIGHTS,
TRADEMARKS OR OTHER RIGHTS.

The name of Princeton University or Princeton may not be used in
advertising or publicity pertaining to distribution of the software
and/or database. Title to copyright in this software, database and
any associated documentation shall at all times remain with
Princeton University and LICENSEE agrees to preserve same.
```

## Offline Wordlist (`app/src/main/assets/wordlist_en.txt`)

- Frequency ranking derived from [hermitdave/FrequencyWords](https://github.com/hermitdave/FrequencyWords)
  (`en_50k.txt`), **MIT License**, Copyright (c) 2016 Hermit Dave.
- Dictionary words from `enable1.txt` (Public Domain), via
  [dolph/dictionary](https://github.com/dolph/dictionary).

## Offline Speech Engine & Models

- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0).
- Silero VAD (`silero_vad.onnx`) and NeMo Parakeet / Whisper models downloaded via
  `scripts/download_models.ps1` from official `k2-fsa/sherpa-onnx` releases (not committed to Git).
