import React from 'react';
import {Pressable, StyleSheet, Text, View} from 'react-native';
import {NativeVideoView} from '../components/NativeVideoView';
import type {ReceiverStatus, StreamStats} from '../types/receiver';

interface PlayerScreenProps {
  status: ReceiverStatus;
  stats: StreamStats;
  onBack: () => void;
}

export function PlayerScreen({status, stats, onBack}: PlayerScreenProps) {
  return (
    <View style={styles.container}>
      <NativeVideoView style={styles.video} keepScreenOn />
      <View style={styles.overlay}>
        <Pressable style={styles.backButton} onPress={onBack}>
          <Text style={styles.backText}>Back</Text>
        </Pressable>
        <Text style={styles.meta}>
          {status.state}
          {stats.resolution ? ` • ${stats.resolution}` : ''}
          {stats.fps ? ` • ${stats.fps} fps` : ''}
        </Text>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#000000',
  },
  video: {
    flex: 1,
  },
  overlay: {
    position: 'absolute',
    top: 16,
    left: 16,
    right: 16,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  backButton: {
    backgroundColor: 'rgba(15, 23, 42, 0.75)',
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 8,
  },
  backText: {
    color: '#F8FAFC',
    fontSize: 14,
    fontWeight: '600',
  },
  meta: {
    color: '#E2E8F0',
    fontSize: 13,
    backgroundColor: 'rgba(15, 23, 42, 0.65)',
    paddingHorizontal: 10,
    paddingVertical: 6,
    borderRadius: 6,
  },
});
