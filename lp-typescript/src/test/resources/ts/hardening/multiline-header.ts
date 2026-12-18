import { Base } from './base';
import { IFoo, IBar } from './interfaces';

class MultiHeader
    extends Base
    implements IFoo, IBar
{
    doIt(): void {
        console.log('it');
    }
}
