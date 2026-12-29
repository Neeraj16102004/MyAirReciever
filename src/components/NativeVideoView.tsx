import React from 'react';
import {
  StyleSheet,
  Text,
  UIManager,
  View,
  requireNativeComponent,
  type ViewProps,
} from 'react-native';

interface NativeVideoViewProps extends ViewProps {
  keepScreenOn?: boolean;
}

const COMPONENT_NAME = 'VideoSurfaceView';
const hasNativeView =
  UIManager.getViewManagerConfig?.(COMPONENT_NAME) != null;

const NativeSurface = hasNativeView
  ? requireNativeComponent<NativeVideoViewProps>(COMPONENT_NAME)
  : null;

export function NativeVideoView({
  keepScreenOn = true,
  style,
  ...rest
}: NativeVideoViewProps) {
  if (!NativeSurface) {
    return (
      <View style={[styles.placeholder, style]} {...rest}>
        <Text style={styles.title}>VideoSurfaceView Placeholder</Text>
        <Text style={styles.subtitle}>
          Link ReceiverPackage in MainApplication.kt to render native video.
        </Text>
      </View>
    );
  }

  return (
    <NativeSurface
      keepScreenOn={keepScreenOn}
      style={style}
      {...rest}
    />
  );
}

const styles = StyleSheet.create({
  placeholder: {
    backgroundColor: '#020617',
    alignItems: 'center',
    justifyContent: 'center',
    padding: 24,
  },
  title: {
    color: '#F8FAFC',
    fontSize: 16,
    fontWeight: '600',
    marginBottom: 8,
  },
  subtitle: {
    color: '#94A3B8',
    fontSize: 13,
    textAlign: 'center',
  },
});
