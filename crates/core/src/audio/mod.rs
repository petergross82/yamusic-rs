//! Чистый звуковой тракт: декодирование, поток, ресемплинг, эквалайзер, кроссфейд, аудиовыход.

pub mod ahead;
pub mod dac;
pub mod decode;
pub mod eq;
pub mod fade;
pub mod flac;
pub mod output;
pub mod pcm;
pub mod stream;
