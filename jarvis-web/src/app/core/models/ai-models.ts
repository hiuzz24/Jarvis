// Strings preserve historical conversation metadata; only DeepSeek is selectable.
export type Provider = string;
export type ChatModel = string;
export const DEEPSEEK_MODEL = 'deepseek-flash';
export function providerForModel(model: string): Provider {
  if (model !== DEEPSEEK_MODEL) throw new Error('Model is not available');
  return 'deepseek';
}
export function modelDisplayName(model: string | null | undefined): string {
  return model === DEEPSEEK_MODEL ? 'DeepSeek V4.1 Flash' : model || 'Mặc định';
}
export function providerDisplayName(provider: string): string {
  return provider === 'deepseek' ? 'DeepSeek' : provider;
}
