export type ReceiverState =
  | 'idle'
  | 'starting'
  | 'advertising'
  | 'connected'
  | 'streaming'
  | 'error';

export type VideoQuality = '720p' | '1080p' | 'auto';

export interface ReceiverConfig {
  deviceName: string;
  port: number;
  videoQuality: VideoQuality;
  audioEnabled: boolean;
  autoStart: boolean;
}

export interface ReceiverStatus {
  state: ReceiverState;
  deviceName: string;
  clientName?: string;
  clientIp?: string;
  error?: string;
}

export interface StreamStats {
  resolution?: string;
  fps?: number;
  audioActive?: boolean;
}

export const DEFAULT_RECEIVER_CONFIG: ReceiverConfig = {
  deviceName: 'MyAirReceiver',
  port: 7000,
  videoQuality: '1080p',
  audioEnabled: true,
  autoStart: false,
};
