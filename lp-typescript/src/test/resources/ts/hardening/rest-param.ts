class RestParamService {
    log(...args: string[]): void {
        console.log(args);
    }

    apply(fn: (x: number) => number, ...values: number[]): void {
        for (const v of values) {
            fn(v);
        }
    }
}
