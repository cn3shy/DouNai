export function callerConfigText(origin: string, key: string, model: string): string {
  return `Base URL: ${origin}/v1\nAPI Key: ${key}\nModel: ${model}`;
}

export function normalizePriceInput(value: string): number {
  const n = Number(value);
  return Number.isFinite(n) && n >= 0 ? n : 0;
}
