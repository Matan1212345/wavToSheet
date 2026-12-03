# Desktop runner

The app's processing code (`app/src/main/java/.../core`, plain Kotlin with no Android imports) also
runs on a computer. It's for checking analysis changes on real recordings; it isn't part of the app.

## Run

You need JDK 17+, the Kotlin compiler, and these jars on the classpath: `onnxruntime` 1.32.0 and
`kotlinx-serialization-core-jvm` / `kotlinx-serialization-json-jvm` 1.11.0 (with the serialization
compiler plugin). And the exported model (`tools/models/export_demucs.py`).

```
kotlinc -jvm-target 17 -cp <jars> -Xplugin=<kotlinx-serialization-compiler-plugin.jar> \
  -d cli.jar app/src/main/java/io/github/matan1212345/wavtosheet/core tools/cli/Main.kt
java -cp cli.jar:<jars>:<kotlin-stdlib.jar> MainKt <input.wav> <songDir> --model=htdemucs_6s.onnx
```

| Option | Meaning |
|---|---|
| `--model=path.onnx` | The exported model (needed for `--stage=all`) |
| `--threads=4` | ONNX Runtime threads |
| `--stage=all` | Decode, separate, analyze and write the parts (default) |
| `--stage=analyze` | Analyze the stems already in `<songDir>` again, then write the parts |
| `--stage=notate` | Only rewrite the parts from `<songDir>/analysis.json` and `edits.json` |
| `--title=…` | The title on the parts (default: the file name) |

The output in `<songDir>/out/` is the same as the app's: `<part>.musicxml`, `<part>.mid`,
`score.musicxml`, `score.mid`, plus `analysis.pretty.json`. The runner prints each stage's time,
the sections (tempo, meter, downbeat, key) and the merge decisions of the section finder.
