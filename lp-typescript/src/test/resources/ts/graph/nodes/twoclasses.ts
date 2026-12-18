export class Circle {
  constructor(private radius: number) {
  }

  area(): number {
    return Math.PI * this.radius * this.radius;
  }
}

/**
 * A square shape.
 */
export class Square {
  side: number;

  area(): number {
    return this.side * this.side;
  }
}
