//! Portable, UI-independent models and metadata parsing.
//! No HTTP, Android/JNI, subprocesses, native player or storage implementation.
#![forbid(unsafe_code)]

pub mod json;
pub mod types;

pub mod search;

pub mod metadata;
