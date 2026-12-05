//! Détection SoC (Tensor / Snapdragon / générique) et topologie CPU (clusters).

use std::collections::BTreeMap;

use serde::Serialize;

use crate::config;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum SocVendor {
    Tensor,
    Snapdragon,
    Generic,
}

#[derive(Debug, Clone, Serialize)]
pub struct SocInfo {
    pub vendor: SocVendor,
    pub model: String,
    pub board_platform: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct CpuCluster {
    pub core_ids: Vec<u32>,
    pub min_freq_khz: u64,
    pub max_freq_khz: u64,
    pub kind: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct CpuTopology {
    pub core_count: u32,
    pub arch: String,
    pub clusters: Vec<CpuCluster>,
}

fn getprop(name: &str) -> Option<String> {
    let out = std::process::Command::new("/system/bin/getprop")
        .arg(name)
        .output()
        .ok()?;
    let value = String::from_utf8_lossy(&out.stdout).trim().to_string();
    if value.is_empty() {
        None
    } else {
        Some(value)
    }
}

fn cpuinfo_hardware() -> Option<String> {
    let text = std::fs::read_to_string("/proc/cpuinfo").ok()?;
    for line in text.lines() {
        if let Some(rest) = line.strip_prefix("Hardware") {
            if let Some(value) = rest.split(':').nth(1) {
                let value = value.trim();
                if !value.is_empty() {
                    return Some(value.to_string());
                }
            }
        }
    }
    None
}

/// Identifie le SoC via `ro.soc.manufacturer`, `ro.soc.model`, `ro.board.platform`
/// et la ligne `Hardware` de `/proc/cpuinfo`. Repli sûr : `Generic`.
pub fn detect_soc() -> SocInfo {
    let manufacturer = getprop("ro.soc.manufacturer").unwrap_or_default();
    let model = getprop("ro.soc.model").unwrap_or_default();
    let board_platform = getprop("ro.board.platform").unwrap_or_default();
    let hardware = cpuinfo_hardware().unwrap_or_default();

    let combined = format!("{} {} {} {}", manufacturer, model, board_platform, hardware)
        .to_lowercase();
    let platform = board_platform.to_lowercase();

    let vendor = if combined.contains("google")
        || combined.contains("tensor")
        || combined.contains("gs10")
        || combined.contains("gs20")
        || combined.contains("zuma")
        || platform.starts_with("gs")
    {
        SocVendor::Tensor
    } else if combined.contains("qualcomm")
        || combined.contains("qcom")
        || combined.contains("snapdragon")
        || combined.contains("kryo")
        || platform.starts_with("sm")
        || platform.starts_with("sdm")
        || platform.starts_with("msm")
    {
        SocVendor::Snapdragon
    } else {
        SocVendor::Generic
    };

    let display_model = if model.is_empty() {
        if hardware.is_empty() {
            platform
        } else {
            hardware
        }
    } else {
        model
    };

    SocInfo {
        vendor,
        model: display_model,
        board_platform,
    }
}

fn parse_cpu_present() -> Vec<u32> {
    match std::fs::read_to_string("/sys/devices/system/cpu/present") {
        Ok(present) => parse_cpu_present_str(&present),
        Err(_) => vec![0],
    }
}

fn parse_cpu_present_str(present: &str) -> Vec<u32> {
    let mut cores = Vec::new();
    for part in present.trim().split(',') {
        let mut range = part.splitn(2, '-');
        let first: u32 = range.next().unwrap_or("0").trim().parse().unwrap_or(0);
        let last: u32 = range
            .next()
            .and_then(|v| v.trim().parse().ok())
            .unwrap_or(first);
        for core in first..=last {
            cores.push(core);
        }
    }
    if cores.is_empty() {
        cores.push(0);
    }
    cores
}

fn core_max_freq_khz(core: u32) -> u64 {
    std::fs::read_to_string(format!(
        "/sys/devices/system/cpu/cpu{}/cpufreq/cpuinfo_max_freq",
        core
    ))
    .ok()
    .and_then(|s| s.trim().parse::<u64>().ok())
    .unwrap_or(0)
}

/// Regroupe les cœurs en clusters par fréquence maximale identique
/// (profil Kryo/perf-efficiency de Tensor comme de Snapdragon).
pub fn detect_cpu() -> CpuTopology {
    let cores = parse_cpu_present();
    let mut by_freq: BTreeMap<u64, Vec<u32>> = BTreeMap::new();
    for &core in &cores {
        by_freq
            .entry(core_max_freq_khz(core))
            .or_default()
            .push(core);
    }

    let mut clusters = Vec::new();
    for (freq, mut ids) in by_freq.into_iter().rev() {
        ids.sort_unstable();
        let kind = if freq >= config::PERF_FREQ_THRESHOLD_KHZ {
            "performance"
        } else {
            "efficiency"
        };
        clusters.push(CpuCluster {
            core_ids: ids,
            min_freq_khz: freq,
            max_freq_khz: freq,
            kind: kind.to_string(),
        });
    }

    CpuTopology {
        core_count: cores.len() as u32,
        arch: std::env::consts::ARCH.to_string(),
        clusters,
    }
}

pub fn performance_cluster_cores(topology: &CpuTopology) -> Option<Vec<u32>> {
    topology
        .clusters
        .iter()
        .find(|c| c.kind == "performance")
        .map(|c| c.core_ids.clone())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_present_string() {
        assert_eq!(parse_cpu_present_str("0-7"), (0..=7).collect::<Vec<u32>>());
        assert_eq!(parse_cpu_present_str("3"), vec![3]);
        assert_eq!(parse_cpu_present_str(""), vec![0]);
    }

    #[test]
    fn performance_cluster_falls_back() {
        let topology = CpuTopology {
            core_count: 1,
            arch: "aarch64".into(),
            clusters: vec![CpuCluster {
                core_ids: vec![0],
                min_freq_khz: 0,
                max_freq_khz: 0,
                kind: "efficiency".into(),
            }],
        };
        assert!(performance_cluster_cores(&topology).is_none());
    }
}
