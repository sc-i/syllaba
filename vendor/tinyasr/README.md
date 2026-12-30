# TinyASR

Syllaba uses the C API of [TinyASR](https://github.com/dkaraush/tinyasr/tree/8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0).
The C interface and 32-bit Android support have been adapted. Test paths and examples were adjusted on 2026-12-30.
See [build instructions](../../README.md) and [notices](../../NOTICE.md).

The bundled TinyLID and TinyPar weights also match the files in [this upstream revision](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84#license), which expressly includes the model files under [Apache-2.0](../../APACHE-2.0.txt). Only gzip headers were normalized. This does not change the license of this vendored code or the en-ru-uk model. Silero VAD carries a [separate MIT notice](../../SILERO-LICENSE).

### Original upstream notice for the vendored revision

tinyasr, including the model files in `models/`, is licensed under the [GNU General Public License v3.0 or later](LICENSE), with an [additional permission for app stores](LICENSE-EXCEPTION.md). If you distribute the app with this library or models, either for non-commercial or commercial use, please contribute to open source and release source code of your app.

Models were trained primarily on [YODAS v3](https://huggingface.co/datasets/espnet/yodas3) (ESPnet, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)), a corpus of Creative Commons-licensed YouTube audio; see the dataset card for per-source attribution. Voice activity detection uses [Silero VAD](https://github.com/snakers4/silero-vad) (MIT).

### Upstream attribution (the Uzbek model is not bundled)

- The Uzbek model was trained in collaboration with [kotib.ai](https://kotib.ai/), which contributed to dataset collection and benchmarking.
