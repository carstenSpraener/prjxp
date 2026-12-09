import { Calculator } from './calculator';

export class Service {
  private calc: Calculator;

  run(): void {
    this.calc.add(1, 2);
    Calculator.reset();
  }
}
