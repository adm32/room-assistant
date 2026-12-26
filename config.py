import sys, yaml
from pathlib import Path
steps = int(sys.argv[1]); strict = int(sys.argv[2]); f = lambda d, weight, truth=False, cut="random": {"features_dir": d, "sampling_weight": weight, "penalty_weight": 1.0, "truth": truth, "truncation_strategy": cut, "type": "mmap"}
yaml.dump({"window_step_ms": 10, "train_dir": "trained", "features": [f("features/yes", 3.0, True, "truncate_start"), f("features/no", 1.5, cut="truncate_start"), f("features/hungarian", 6.0), f("negative/speech", 8.0), f("negative/dinner_party", 8.0), f("negative/no_speech", 4.0), f("negative/dinner_party_eval", 0.0, cut="split")],
    "training_steps": [steps, steps // 4], "positive_class_weight": [1, 1], "negative_class_weight": [strict, strict], "learning_rates": [0.001, 0.0002], "batch_size": 128, "time_mask_max_size": [0, 0], "time_mask_count": [0, 0], "freq_mask_max_size": [0, 0], "freq_mask_count": [0, 0],
    "eval_step_interval": max(100, steps // 24), "clip_duration_ms": 1500, "target_minimization": 0.9, "minimization_metric": None, "maximization_metric": "average_viable_recall"}, open("training.yaml", "w"))
