"""Export a 2-stem (vocals / accompaniment) Spleeter model to TensorFlow Lite (.tflite).

NOTE ON PYTHON / TENSORFLOW VERSIONS:
Deezer's `spleeter` package relies on legacy TensorFlow 2.5 - 2.12 APIs and Python 3.8 - 3.10.
Create an isolated virtual environment before running this script:

    python3.9 -m venv .venv-spleeter
    source .venv-spleeter/bin/activate   # or .venv-spleeter\\Scripts\\activate on Windows
    pip install "spleeter==2.4.0" "tensorflow>=2.9,<2.13"

Usage:
    python ml/export_spleeter_tflite.py --output app/src/main/assets/stem_separator.tflite

After generating the `.tflite` file, either:
1. Place it in `app/src/main/assets/stem_separator.tflite` (and uncomment
   `tensorflow-lite-select-tf-ops` in `app/build.gradle.kts` if Spleeter STFT ops are used), OR
2. Copy the `.tflite` file to your Android phone and tap the Engine badge -> "Import .tflite Model".
"""

from __future__ import annotations

import argparse
import os
import tempfile
from pathlib import Path

import tensorflow as tf


def export_spleeter_saved_model(export_dir: Path, chunk_samples: int) -> None:
    """Exports Spleeter 2-stems as a TensorFlow SavedModel with explicit waveform signature."""
    from spleeter.model import model_fn
    from spleeter.utils.configuration import load_configuration

    params = load_configuration("spleeter:2stems")
    # Ensure checkpoint is downloaded via Spleeter's provider
    from spleeter.separator import Separator

    sep = Separator("spleeter:2stems")
    model_dir = sep._params["model_dir"]

    def serving_input_receiver_fn():
        waveform = tf.compat.v1.placeholder(
            dtype=tf.float32,
            shape=[chunk_samples, 2],
            name="waveform",
        )
        return tf.estimator.export.ServingInputReceiver(
            features={"waveform": waveform},
            receiver_tensors={"waveform": waveform},
        )

    estimator = tf.estimator.Estimator(
        model_fn=model_fn,
        model_dir=model_dir,
        params=params,
    )
    exported_path = estimator.export_saved_model(
        str(export_dir),
        serving_input_receiver_fn,
    )
    print(f"Exported SavedModel to: {exported_path.decode('utf-8')}")


def convert_saved_model_to_tflite(saved_model_dir: Path, output_path: Path, fp16: bool) -> None:
    # estimator.export_saved_model writes into a timestamped subdirectory
    subdirs = sorted([p for p in saved_model_dir.iterdir() if p.is_dir()])
    target_dir = subdirs[-1] if subdirs else saved_model_dir

    converter = tf.lite.TFLiteConverter.from_saved_model(str(target_dir))
    converter.target_spec.supported_ops = [
        tf.lite.OpsSet.TFLITE_BUILTINS,
        tf.lite.OpsSet.SELECT_TF_OPS,
    ]
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    if fp16:
        converter.target_spec.supported_types = [tf.float16]

    tflite_bytes = converter.convert()
    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_bytes(tflite_bytes)
    size_mb = len(tflite_bytes) / (1024 * 1024)
    print(f"Saved TFLite model to {output_path} ({size_mb:.2f} MB)")


def verify_tflite_model(model_path: Path) -> None:
    interpreter = tf.lite.Interpreter(model_path=str(model_path))
    interpreter.allocate_tensors()
    print("Input details:", interpreter.get_input_details())
    print("Output details:", interpreter.get_output_details())


def main() -> None:
    parser = argparse.ArgumentParser(description="Export Spleeter 2-stems to TFLite for StemSolo.")
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("app/src/main/assets/stem_separator.tflite"),
        help="Destination path for the .tflite flatbuffer.",
    )
    parser.add_argument(
        "--chunk-seconds",
        type=int,
        default=6,
        help="Fixed audio chunk length in seconds (at 44.1 kHz). Default: 6s.",
    )
    parser.add_argument(
        "--fp16",
        action="store_true",
        help="Use FP16 weight quantization (~50% smaller file size).",
    )
    args = parser.parse_args()

    chunk_samples = 44100 * args.chunk_seconds
    with tempfile.TemporaryDirectory(prefix="spleeter_export_") as tmp:
        saved_model_dir = Path(tmp) / "saved_model"
        saved_model_dir.mkdir(parents=True, exist_ok=True)
        export_spleeter_saved_model(saved_model_dir, chunk_samples)
        convert_saved_model_to_tflite(saved_model_dir, args.output, fp16=args.fp16)

    if os.path.exists(args.output):
        verify_tflite_model(args.output)


if __name__ == "__main__":
    main()
