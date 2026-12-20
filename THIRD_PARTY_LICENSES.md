# Third-Party Licenses & Attributions

The **HSK 3.0 Offline Practice Application** source code is licensed under the [MIT License](LICENSE). It bundles or builds against the following third-party assets, datasets, and open-source libraries under their respective licenses:

## Bundled Assets & Local Libraries

- **LXGW WenKai GB (subsetted WOFF2)** — `src/main/resources/static/fonts/LXGWWenKaiGB-Regular.woff2`
  - License: **SIL Open Font License 1.1**
  - Full license text: [`src/main/resources/static/fonts/OFL-LXGW-WenKai-GB.txt`](src/main/resources/static/fonts/OFL-LXGW-WenKai-GB.txt)
- **sherpa-onnx & `sherpa-onnx-jvm` (`2.0.4`)** — `libs/repo/com/k2fsa/sherpa/onnx/sherpa-onnx-jvm/2.0.4/`
  - Source: k2-fsa / Next-gen Kaldi (`https://github.com/k2-fsa/sherpa-onnx`)
  - License: **Apache License 2.0**

## Offline Datasets (Generated via `data-prep/`)

The following datasets are not committed in git (excluded by `.gitignore`) and are processed locally by the `data-prep/` scripts:

- **CC-CEDICT** (Chinese–English dictionary) — MDBG (`https://www.mdbg.net/chinese/dictionary?page=cc-cedict`)
  - License: **Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)**
- **Make Me a Hanzi** (stroke-order graphics & character metadata) — `https://github.com/skishore/makemeahanzi`
  - License: **Arphic Public License** (stroke graphics) / **LGPL** (dictionary metadata)
- **Tatoeba Mandarin–English Corpus** (example sentences) — `https://tatoeba.org/`
  - License: **Creative Commons Attribution 2.0 France (CC BY 2.0 FR)**
- **HSK 3.0 Vocabulary Dataset (2025 syllabus, 11,000 entries)** — `itsyujay/hsk3-vocabulary` (`https://github.com/itsyujay/hsk3-vocabulary`)
  - License: **Creative Commons Attribution 4.0 International (CC BY 4.0)**
  - Fetched locally and in CI by `data-prep/fetch_open_datasets.py` to generate `src/main/resources/data/hsk-vocab-1-9.json`.
  - Optional: users with their own lawfully obtained HSK 3.0 source PDFs may still extract them locally via `PdfVocabularyExtractor`.

## Runtime Models (Fetched Locally)

- **SenseVoice int8 Mandarin ASR model** (`./data-prep/fetch_asr_model.sh`) — `https://github.com/k2-fsa/sherpa-onnx/releases`
  - License: **Apache License 2.0**
- **matcha-icefall-zh-baker TTS model** (`./data-prep/build_audio.sh`) — used only inside the optional audio-generation helper container.

## Core Java Dependencies

Major runtime dependencies declared in [`pom.xml`](pom.xml) (Spring Boot, Spring Security, Spring JDBC, Flyway, SQLite JDBC, Apache PDFBox, Jackson 3) are distributed under the **Apache License 2.0** (with respective transitive licenses documented by each upstream project).
