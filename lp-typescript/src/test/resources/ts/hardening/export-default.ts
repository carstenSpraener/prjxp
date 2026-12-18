import { Injectable } from '@angular/core';

export default class DefaultService {
    private http: string;

    doWork(): void {
        console.log('working');
    }
}
