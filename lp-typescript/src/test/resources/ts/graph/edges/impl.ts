import { Base, Shape } from './base';

export class Circle extends Base implements Shape {
  radius: number;
  center: Point;

  area(): number {
    return Math.PI * this.radius * this.radius;
  }
}
