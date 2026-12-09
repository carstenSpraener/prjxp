/**
 * Adds two numbers.
 */
export function add(a: number, b: number)
{
    return a + b;
}

function wrap()
{
    function inner()
    {
        return 42;
    }
    return inner();
}
