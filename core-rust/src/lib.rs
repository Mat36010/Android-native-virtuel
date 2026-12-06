//! Moteur coeur Rust : détection matérielle, gestion des instances,
//! montage isolé, exécution et pont JNI vers l'interface Kotlin.

pub mod archive;
pub mod bridge;
pub mod config;
pub mod error;
pub mod ffi;
pub mod hw;
pub mod instance;
pub mod mount;
pub mod rootauto;
pub mod runtime;
