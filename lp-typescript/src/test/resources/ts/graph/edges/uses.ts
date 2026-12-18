import { Circle } from './impl';

export class Uses {
  circle: Circle;
  list: Promise<Circle[]>;
  element: HTMLElement;
  node: Node;

  scale(factor: number, other: Circle): Circle {
    return other;
  }
}

class Node {
  next: Node;
}
