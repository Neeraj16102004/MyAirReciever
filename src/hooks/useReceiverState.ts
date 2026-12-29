import {useCallback, useEffect, useState} from 'react';
import {
  getStatus,
  isNativeModuleAvailable,
  startReceiver,
  stopReceiver,
  subscribeReceiverState,
  subscribeStreamStats,
  updateConfig as updateNativeConfig,
} from '../services/receiverBridge';
import {
  DEFAULT_RECEIVER_CONFIG,
  type ReceiverConfig,
  type ReceiverStatus,
  type StreamStats,
} from '../types/receiver';

export function useReceiverState() {
  const [config, setConfig] = useState<ReceiverConfig>(DEFAULT_RECEIVER_CONFIG);
  const [status, setStatus] = useState<ReceiverStatus>({
    state: 'idle',
    deviceName: DEFAULT_RECEIVER_CONFIG.deviceName,
  });
  const [stats, setStats] = useState<StreamStats>({});

  useEffect(() => {
    let mounted = true;

    getStatus()
      .then(initial => {
        if (mounted) {
          setStatus(initial);
        }
      })
      .catch(() => {
        // Keep default idle state if native status query fails during early setup.
      });

    const unsubState = subscribeReceiverState(next => {
      if (mounted) {
        setStatus(next);
      }
    });

    const unsubStats = subscribeStreamStats(next => {
      if (mounted) {
        setStats(next);
      }
    });

    return () => {
      mounted = false;
      unsubState();
      unsubStats();
    };
  }, []);

  const start = useCallback(async () => {
    const next = await startReceiver(config);
    setStatus(next);
  }, [config]);

  const stop = useCallback(async () => {
    const next = await stopReceiver();
    setStatus(next);
  }, []);

  const applyConfig = useCallback(
    async (partial: Partial<ReceiverConfig>) => {
      const nextConfig = {...config, ...partial};
      setConfig(nextConfig);
      const nextStatus = await updateNativeConfig(nextConfig);
      setStatus(nextStatus);
    },
    [config],
  );

  return {
    config,
    status,
    stats,
    isNativeModuleAvailable,
    start,
    stop,
    applyConfig,
  };
}
