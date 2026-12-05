//! Détection matérielle de l'hôte : SoC, topologie CPU et GPU.

pub mod cpu;
pub mod gpu;

use serde::Serialize;

/// Rapport matériel complet renvoyé à Kotlin (JSON via JNI).
#[derive(Debug, Clone, Serialize)]
pub struct HardwareReport {
    pub soc: cpu::SocInfo,
    pub cpu: cpu::CpuTopology,
    pub gpu: gpu::GpuInfo,
}

/// Détecte le matériel hôte. Ne panique jamais : chaque sous-détection
/// retombe sur des valeurs sûres ("generic"/"other") si une source est absente.
pub fn detect() -> HardwareReport {
    let soc = cpu::detect_soc();
    let cpu = cpu::detect_cpu();
    let gpu = gpu::detect_gpu(&soc.board_platform);
    HardwareReport { soc, cpu, gpu }
}
