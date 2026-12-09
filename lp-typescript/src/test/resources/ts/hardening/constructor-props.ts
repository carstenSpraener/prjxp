import { HttpClient } from '@angular/common/http';

class ServiceWithProps {
    constructor(private http: HttpClient, public readonly baseUrl: string, normal: number) {
        this.baseUrl = baseUrl;
    }

    get(url: string): string {
        return this.baseUrl + url;
    }
}
