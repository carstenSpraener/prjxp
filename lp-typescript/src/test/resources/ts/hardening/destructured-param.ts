interface Options {
    a: string;
    b: number;
}

class DestructuredService {
    apply({ a, b }: Options): void {
        console.log(a, b);
    }

    applyArray([x, y]: [number, number]): void {
        console.log(x, y);
    }
}
