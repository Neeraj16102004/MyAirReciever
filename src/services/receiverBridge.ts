import {NativeEventEmitter, NativeModules} from 'react-native';
import type {
  ReceiverConfig,
  ReceiverStatus,
  StreamStats,
} from '../types/receiver';

interface NativeReceiverModule {
  startReceiver(config: ReceiverConfig): Promise<ReceiverStatus>;
  stopReceiver(): Promise<ReceiverStatus>;
  getStatus(): Promise<ReceiverStatus>;
  updateConfig(config: ReceiverConfig): Promise<ReceiverStatus>;
  addListener?(eventName: string): void;
  removeListeners?(count: number): void;
}

const nativeModule: NativeReceiverModule | undefined =
  NativeModules.ReceiverModule;

const emitter = nativeModule ? new NativeEventEmitter(nativeModule as any) : null;

export const isNativeModuleAvailable = Boolean(nativeModule);

// Fallback mock so the JS UI stays usable before the Android module is wired.
let mockStatus: ReceiverStatus = {
  state: 'idle',
  deviceName: 'MyAirReceiver',
};

type StateListener = (status: ReceiverStatus) => void;
const mockListeners = new Set<StateListener>();

function emitMockStatus(next: ReceiverStatus) {
  mockStatus = next;
  mockListeners.forEach(listener => listener(next));
}

export async function startReceiver(
  config: ReceiverConfig,
): Promise<ReceiverStatus> {
  if (nativeModule) {
    return nativeModule.startReceiver(config);
  }
  const status: ReceiverStatus = {
    state: 'advertising',
    deviceName: config.deviceName,
  };
  emitMockStatus(status);
  return status;
}

export async function stopReceiver(): Promise<ReceiverStatus> {
  if (nativeModule) {
    return nativeModule.stopReceiver();
  }
  const status: ReceiverStatus = {
    state: 'idle',
    deviceName: mockStatus.deviceName,
  };
  emitMockStatus(status);
  return status;
}

export async function getStatus(): Promise<ReceiverStatus> {
  if (nativeModule) {
    return nativeModule.getStatus();
  }
  return mockStatus;
}

export async function updateConfig(
  config: ReceiverConfig,
): Promise<ReceiverStatus> {
  if (nativeModule) {
    return nativeModule.updateConfig(config);
  }
  const status: ReceiverStatus = {
    ...mockStatus,
    deviceName: config.deviceName,
  };
  emitMockStatus(status);
  return status;
}

export function subscribeReceiverState(listener: StateListener): () => void {
  if (emitter) {
    const subscription = emitter.addListener(
      'receiverStateChanged',
      event => listener(event as ReceiverStatus),
    );
    return () => subscription.remove();
  }
  mockListeners.add(listener);
  return () => {
    mockListeners.delete(listener);
  };
}

export function subscribeStreamStats(
  listener: (stats: StreamStats) => void,
): () => void {
  if (emitter) {
    const subscription = emitter.addListener(
      'streamStats',
      event => listener(event as StreamStats),
    );
    return () => subscription.remove();
  }
  return () => {};
}
