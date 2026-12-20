package com.github.catvod.wasm;

final class WasmLimitException extends RuntimeException {

  WasmLimitException(String message) {
    super(message);
  }
}
