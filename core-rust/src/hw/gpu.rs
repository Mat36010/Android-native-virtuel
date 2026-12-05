//! Détection GPU : Mali (Tensor) / Adreno (Snapdragon), Vulkan, OpenCL,
//! version OpenGL ES et chemins de pilotes vendor disponibles.

use std::path::Path;

use serde::Serialize;

#[derive(Debug, Clone, Serialize)]
pub struct GpuInfo {
    pub vendor: String,
    pub renderer: String,
    pub gles_version: String,
    pub vulkan: bool,
    pub opencl: bool,
    pub driver_paths: Vec<String>,
}

/// Interroge `dumpsys SurfaceFlinger` pour récupérer les chaînes EGL
/// (vendor, renderer, version GLES). Échoue silencieusement sans shell privilégié.
fn gles_strings() -> Option<(String, String, String)> {
    let out = std::process::Command::new("/system/bin/dumpsys")
        .arg("SurfaceFlinger")
        .output()
        .ok()?;
    let text = String::from_utf8_lossy(&out.stdout);
    for line in text.lines() {
        if let Some(idx) = line.find("GLES:") {
            let rest = line[idx + 5..].trim();
            let parts: Vec<&str> = rest.splitn(3, ',').collect();
            let vendor = parts.first().unwrap_or(&"").trim().to_string();
            let renderer = parts.get(1).unwrap_or(&"").trim().to_string();
            let version = parts.get(2).unwrap_or(&"").trim().to_string();
            return Some((vendor, renderer, version));
        }
    }
    None
}

fn exists(path: &str) -> bool {
    Path::new(path).exists()
}

fn vulkan_available(platform: &str) -> bool {
    let candidates = [
        format!("/vendor/lib64/hw/vulkan.{}.so", platform),
        "/vendor/lib64/hw/vulkan.mali.so".to_string(),
        "/vendor/lib64/hw/vulkan.qcom.so".to_string(),
        "/vendor/lib64/hw/vulkan.adreno.so".to_string(),
        "/dev/kgsl-3d0".to_string(),
    ];
    candidates.iter().any(|p| exists(p))
}

fn opencl_available() -> bool {
    ["/vendor/lib64/libOpenCL.so", "/system/lib64/libOpenCL.so"]
        .iter()
        .any(|p| exists(p))
}

/// Chemins de pilotes présents sur l'appareil (Mali, Adreno, KGSL, Turnip...).
fn driver_paths(platform: &str) -> Vec<String> {
    let candidates = [
        format!("/vendor/lib64/hw/vulkan.{}.so", platform),
        "/vendor/lib64/hw/vulkan.mali.so".to_string(),
        "/vendor/lib64/hw/vulkan.qcom.so".to_string(),
        "/vendor/lib64/hw/vulkan.adreno.so".to_string(),
        "/vendor/lib64/hw/vulkan.turnip.so".to_string(),
        "/vendor/lib64/egl/libGLES_mali.so".to_string(),
        "/vendor/lib64/egl/libGLESv2_adreno.so".to_string(),
        "/vendor/lib64/libOpenCL.so".to_string(),
        "/system/lib64/libOpenCL.so".to_string(),
        "/dev/kgsl-3d0".to_string(),
    ];
    candidates.into_iter().filter(|p| exists(p)).collect()
}

/// Déduit le vendor GPU du renderer EGL, avec repli sur la plateforme du SoC.
fn gpu_vendor(renderer: &str, platform: &str) -> String {
    let lower = renderer.to_lowercase();
    if lower.contains("mali") {
        return "mali".to_string();
    }
    if lower.contains("adreno") {
        return "adreno".to_string();
    }
    let platform = platform.to_lowercase();
    if platform.starts_with("gs") || platform.contains("zuma") || platform.contains("tensor") {
        "mali".to_string()
    } else if platform.starts_with("sm") || platform.starts_with("sdm") || platform.starts_with("msm")
    {
        "adreno".to_string()
    } else {
        "other".to_string()
    }
}

pub fn detect_gpu(platform: &str) -> GpuInfo {
    let strings = gles_strings();
    let renderer = strings
        .as_ref()
        .map(|(_, r, _)| r.clone())
        .unwrap_or_default();
    let gles_version = strings
        .as_ref()
        .map(|(_, _, v)| v.clone())
        .unwrap_or_default();

    GpuInfo {
        vendor: gpu_vendor(&renderer, platform),
        renderer,
        gles_version,
        vulkan: vulkan_available(platform),
        opencl: opencl_available(),
        driver_paths: driver_paths(platform),
    }
}
