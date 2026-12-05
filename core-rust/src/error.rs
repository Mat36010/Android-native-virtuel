//! Erreurs unifiées du moteur (`Result<T, CoreError>`).

use std::fmt;

#[derive(Debug)]
pub enum CoreError {
    Io(std::io::Error),
    Json(serde_json::Error),
    Jni(jni::errors::Error),
    Invalid(String),
    Unsupported(String),
    NotFound(String),
}

impl fmt::Display for CoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CoreError::Io(e) => write!(f, "erreur I/O: {}", e),
            CoreError::Json(e) => write!(f, "erreur de sérialisation: {}", e),
            CoreError::Jni(e) => write!(f, "erreur JNI: {}", e),
            CoreError::Invalid(msg) => write!(f, "entrée invalide: {}", msg),
            CoreError::Unsupported(msg) => write!(f, "opération non supportée: {}", msg),
            CoreError::NotFound(msg) => write!(f, "introuvable: {}", msg),
        }
    }
}

impl std::error::Error for CoreError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            CoreError::Io(e) => Some(e),
            CoreError::Json(e) => Some(e),
            CoreError::Jni(e) => Some(e),
            _ => None,
        }
    }
}

impl From<std::io::Error> for CoreError {
    fn from(e: std::io::Error) -> Self {
        CoreError::Io(e)
    }
}

impl From<serde_json::Error> for CoreError {
    fn from(e: serde_json::Error) -> Self {
        CoreError::Json(e)
    }
}

impl From<jni::errors::Error> for CoreError {
    fn from(e: jni::errors::Error) -> Self {
        CoreError::Jni(e)
    }
}

pub type Result<T> = std::result::Result<T, CoreError>;
