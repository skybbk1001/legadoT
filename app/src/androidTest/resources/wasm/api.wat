(module
    (memory (export "memory") 1 128)
    (table (export "table") 0 4096 funcref)
    (global $heap (mut i32) (i32.const 1024))
    (func (export "add") (param i32 i32) (result i32) local.get 0 local.get 1 i32.add)
    (func (export "add64") (param i64 i64) (result i64) local.get 0 local.get 1 i64.add)
    (func (export "addf32") (param f32 f32) (result f32) local.get 0 local.get 1 f32.add)
    (func (export "addf64") (param f64 f64) (result f64) local.get 0 local.get 1 f64.add)
    (func (export "noop"))
    (func (export "alloc") (param $n i32) (result i32)
      (local $p i32) global.get $heap local.set $p
      global.get $heap local.get $n i32.add global.set $heap local.get $p)
    (func (export "dealloc") (param i32))
    ;; Packed result ABI: (ptr << 32) | unsigned(len), allows identity output.
    (func (export "echo_pair") (param $ptr i32) (param $len i32) (result i64)
      local.get $ptr i64.extend_i32_u i64.const 32 i64.shl
      local.get $len i64.extend_i32_u i64.or)
    (func (export "grow_to_128") (result i32) i32.const 127 memory.grow)
    (func (export "grow_over_limit") (result i32) i32.const 1 memory.grow))
