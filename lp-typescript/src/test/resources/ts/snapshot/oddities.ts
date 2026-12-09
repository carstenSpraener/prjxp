// A commented out class must not be detected:
// class Ghost {

export class OddService {
    constructor(private config: string) {
        this.buffer = "open { close } braces";
    }

    process(input: string) {
        if (input.length > 0) {
            console.log(input);
        }
    }
}
