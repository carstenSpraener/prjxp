import { Base } from './base';

export class Calculator extends Base {
  constructor() {
    super.log("init");
  }

  add(a: number, b: number): number {
    this.check();
    check();
    return a + b;
  }

  check(): void {
  }

  compute(): number {
    const c: Calculator = new Calculator();
    c.add(1, 2);
    return c.add(1, 2);
  }

  reset(): void {
  }
}
