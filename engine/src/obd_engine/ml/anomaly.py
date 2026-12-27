from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import pandas as pd
from sklearn.ensemble import IsolationForest
from sklearn.metrics import f1_score, precision_score, recall_score, roc_auc_score
from sklearn.preprocessing import RobustScaler

from obd_engine.ml.features import MODEL_FEATURE_COLS


@dataclass(frozen=True, slots=True)
class EvaluationMetrics:
    samples: int
    positive_samples: int
    precision: float
    recall: float
    f1: float
    roc_auc: float | None
    false_positive_rate: float


class AnomalyDetector:
    def __init__(self, contamination: float = 0.03, n_estimators: int = 200, random_state: int = 42) -> None:
        self.scaler = RobustScaler()
        self.model = IsolationForest(
            n_estimators=n_estimators,
            contamination=contamination,
            random_state=random_state,
            n_jobs=-1,
        )
        self._fitted = False

    def fit(self, healthy_features: pd.DataFrame) -> AnomalyDetector:
        x_raw = healthy_features[list(MODEL_FEATURE_COLS)].to_numpy(dtype=np.float64)
        x_scaled = self.scaler.fit_transform(x_raw)
        self.model.fit(x_scaled)
        self._fitted = True
        return self

    def score(self, features: pd.DataFrame) -> pd.DataFrame:
        if not self._fitted:
            raise RuntimeError("AnomalyDetector must be fitted before scoring")
        x_raw = features[list(MODEL_FEATURE_COLS)].to_numpy(dtype=np.float64)
        x_scaled = self.scaler.transform(x_raw)
        raw_preds = self.model.predict(x_scaled)
        decision = self.model.decision_function(x_scaled)
        return pd.DataFrame(
            {
                "ml_anomaly": (raw_preds == -1).astype(int),
                "anomaly_score": -decision,
            },
            index=features.index,
        )


def compute_metrics(y_true: np.ndarray, y_pred: np.ndarray, scores: np.ndarray | None = None) -> EvaluationMetrics:
    y_t = y_true.astype(int)
    y_p = y_pred.astype(int)
    neg = int((y_t == 0).sum())
    fp = int(((y_t == 0) & (y_p == 1)).sum())
    auc: float | None = None
    if scores is not None and len(np.unique(y_t)) == 2:
        auc = round(float(roc_auc_score(y_t, scores)), 4)

    return EvaluationMetrics(
        samples=int(len(y_t)),
        positive_samples=int(y_t.sum()),
        precision=round(float(precision_score(y_t, y_p, zero_division=0)), 4),
        recall=round(float(recall_score(y_t, y_p, zero_division=0)), 4),
        f1=round(float(f1_score(y_t, y_p, zero_division=0)), 4),
        roc_auc=auc,
        false_positive_rate=round(fp / neg, 4) if neg > 0 else 0.0,
    )