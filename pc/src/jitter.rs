//! Jitter buffer: segura alguns milissegundos de áudio para absorver a variação
//! de chegada dos pacotes da rede, e compensa a diferença de relógio entre o
//! celular e a placa de som ajustando levemente a velocidade de leitura.

use std::collections::VecDeque;

pub struct JitterBuffer {
    buf: VecDeque<f32>,
    primed: bool,
    /// Quantidade alvo de amostras guardadas (latência desejada).
    target: usize,
    /// Acima disso descartamos áudio antigo (evita latência crescente).
    max: usize,
    pub underruns: u64,
}

impl JitterBuffer {
    pub fn new(sample_rate: u32, target_ms: u32, max_ms: u32) -> Self {
        let target = (sample_rate as usize * target_ms as usize) / 1000;
        let max = (sample_rate as usize * max_ms as usize) / 1000;
        Self { buf: VecDeque::with_capacity(max * 2), primed: false, target, max, underruns: 0 }
    }

    pub fn reset(&mut self, sample_rate: u32, target_ms: u32, max_ms: u32) {
        *self = Self::new(sample_rate, target_ms, max_ms);
    }

    pub fn push(&mut self, samples: impl IntoIterator<Item = f32>) {
        self.buf.extend(samples);
        if self.buf.len() > self.max {
            let excess = self.buf.len() - self.target;
            self.buf.drain(..excess);
        }
    }

    /// Insere silêncio (usado quando pacotes se perdem na rede).
    pub fn push_silence(&mut self, n: usize) {
        self.push(std::iter::repeat_n(0.0, n));
    }

    /// Próxima amostra, ou silêncio se o buffer ainda está enchendo / esvaziou.
    pub fn pop(&mut self) -> f32 {
        if !self.primed {
            if self.buf.len() >= self.target {
                self.primed = true;
            } else {
                return 0.0;
            }
        }
        match self.buf.pop_front() {
            Some(s) => s,
            None => {
                self.primed = false;
                self.underruns += 1;
                0.0
            }
        }
    }

    /// Fator de correção de velocidade (±0,5%) conforme o buffer está acima ou
    /// abaixo do alvo. Compensa o drift de relógio sem cortes audíveis.
    pub fn drift_factor(&self) -> f64 {
        if !self.primed || self.target == 0 {
            return 1.0;
        }
        let err = (self.buf.len() as f64 - self.target as f64) / self.target as f64;
        1.0 + err.clamp(-1.0, 1.0) * 0.005
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn primes_before_playing() {
        let mut j = JitterBuffer::new(1000, 10, 100); // alvo = 10 amostras
        j.push([1.0; 5]);
        assert_eq!(j.pop(), 0.0); // ainda enchendo
        j.push([1.0; 5]);
        assert_eq!(j.pop(), 1.0);
    }

    #[test]
    fn drops_when_too_full() {
        let mut j = JitterBuffer::new(1000, 10, 50);
        j.push(std::iter::repeat_n(1.0, 60));
        assert_eq!(j.buf.len(), 10);
    }

    #[test]
    fn counts_underrun() {
        let mut j = JitterBuffer::new(1000, 2, 50);
        j.push([1.0, 1.0]);
        j.pop();
        j.pop();
        j.pop();
        assert_eq!(j.underruns, 1);
    }
}
