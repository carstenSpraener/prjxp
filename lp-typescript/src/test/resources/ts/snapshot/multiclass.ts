import { Injectable } from '@angular/core';

/**
 * Outer service with a nested helper.
 */
export class OuterService {
    private inner = new Inner();

    /**
     * Does the outer thing.
     */
    doOuter(): void {
        console.log('outer');
    }

    class Inner {
        doInner(): void {
            console.log('inner');
        }
    }
}
