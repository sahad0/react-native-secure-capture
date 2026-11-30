import {
  TurboModuleRegistry,
  type CodegenTypes,
  type TurboModule,
} from 'react-native';

// Raw native interface. Apps should use the typed wrappers in index.tsx.
// Objects cross the bridge as plain maps; the shapes are documented in types.ts.
export interface Spec extends TurboModule {
  captureDocument(
    options: CodegenTypes.UnsafeObject
  ): Promise<CodegenTypes.UnsafeObject>;
  analyzeImage(uri: string): Promise<CodegenTypes.UnsafeObject>;
  discardCapture(uri: string): Promise<boolean>;
  wipeTempFiles(): Promise<number>;

  saveSecure(
    uri: string,
    requireBiometrics: boolean
  ): Promise<CodegenTypes.UnsafeObject>;
  readSecure(
    itemId: string,
    output: string,
    promptTitle: string,
    promptSubtitle: string,
    promptCancel: string
  ): Promise<CodegenTypes.UnsafeObject>;
  deleteSecure(itemId: string): Promise<boolean>;
  listSecure(): Promise<CodegenTypes.UnsafeObject[]>;

  isBiometricAvailable(): Promise<CodegenTypes.UnsafeObject>;
}

export default TurboModuleRegistry.get<Spec>('SecureCapture');
