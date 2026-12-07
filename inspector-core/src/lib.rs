//! inspector-core — moteur d'analyse logcat de Vortex Inspector.
//!
//! Miroir Rust de la logique Kotlin (`LogParser`, `LogParser.matchesFilters`,
//! `DiagnosticAnalyzer`) : parsing du format `logcat -v threadtime` sans
//! expression régulière, filtrage des entrées (niveaux, mot-clé, package, PID)
//! et diagnostic heuristique (kills process, crashs Java/ANR/natifs, untrusted
//! touch, échecs Binder).
//!
//! Le crate est compilé en `cdylib` pour l'intégration JNI côté Android
//! (`libinspector_core.so`, voir `ffi.rs`) et en `rlib` pour les tests hôte.

pub mod diag;
pub mod ffi;
pub mod filter;
pub mod parser;
