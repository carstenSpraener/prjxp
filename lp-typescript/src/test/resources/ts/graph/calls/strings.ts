export class Strings {
  c(): void {
  }

  run(obj): void {
    obj.unknown();
  }

  quoted(): void {
    const s = "foo.bar()";
    const t = 'baz.qux()';
    const u = `tpl.waldo()`;
    // comment.call()
    /* block.call() */
  }

  chained(a: Strings): void {
    a.b().c();
  }

  self(): void {
    this.self();
  }
}
