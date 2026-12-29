import React from 'react';
import {Pressable, StyleSheet, Switch, Text, View} from 'react-native';
import type {ReceiverConfig, VideoQuality} from '../types/receiver';

interface SettingsScreenProps {
  config: ReceiverConfig;
  onUpdate: (partial: Partial<ReceiverConfig>) => Promise<void>;
}

const QUALITIES: VideoQuality[] = ['720p', '1080p', 'auto'];

export function SettingsScreen({config, onUpdate}: SettingsScreenProps) {
  return (
    <View style={styles.container}>
      <Text style={styles.heading}>Settings</Text>

      <View style={styles.section}>
        <Text style={styles.label}>Preferred Video Quality</Text>
        <View style={styles.row}>
          {QUALITIES.map(quality => {
            const active = config.videoQuality === quality;
            return (
              <Pressable
                key={quality}
                style={[styles.chip, active && styles.chipActive]}
                onPress={() => onUpdate({videoQuality: quality})}>
                <Text style={[styles.chipText, active && styles.chipTextActive]}>
                  {quality}
                </Text>
              </Pressable>
            );
          })}
        </View>
      </View>

      <View style={styles.toggleRow}>
        <Text style={styles.label}>Enable Audio Output</Text>
        <Switch
          value={config.audioEnabled}
          onValueChange={audioEnabled => onUpdate({audioEnabled})}
        />
      </View>

      <View style={styles.toggleRow}>
        <Text style={styles.label}>Auto-start on App Launch</Text>
        <Switch
          value={config.autoStart}
          onValueChange={autoStart => onUpdate({autoStart})}
        />
      </View>

      <Text style={styles.note}>
        Note: Persist these settings later with AsyncStorage or native
        SharedPreferences.
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    padding: 20,
    gap: 20,
  },
  heading: {
    color: '#F8FAFC',
    fontSize: 24,
    fontWeight: '700',
  },
  section: {
    gap: 10,
  },
  label: {
    color: '#E2E8F0',
    fontSize: 16,
  },
  row: {
    flexDirection: 'row',
    gap: 10,
  },
  chip: {
    borderWidth: 1,
    borderColor: '#334155',
    borderRadius: 8,
    paddingHorizontal: 14,
    paddingVertical: 8,
  },
  chipActive: {
    backgroundColor: '#0EA5E9',
    borderColor: '#0EA5E9',
  },
  chipText: {
    color: '#CBD5E1',
    fontWeight: '500',
  },
  chipTextActive: {
    color: '#FFFFFF',
  },
  toggleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  note: {
    color: '#94A3B8',
    fontSize: 13,
  },
});
