export class Base {
  kind: string;
}

export interface Shape {
  area(): number;
}

export class Point {
  x: number;
  y: number;
}
