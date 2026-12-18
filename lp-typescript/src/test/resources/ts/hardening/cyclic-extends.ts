class CyclicA extends CyclicB {
    a(): void {
        console.log('a');
    }
}

class CyclicB extends CyclicA {
    b(): void {
        console.log('b');
    }
}
