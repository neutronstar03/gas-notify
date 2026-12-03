import { describe, expect, spyOn, test } from 'bun:test'
import vectors from '../fixtures/parity.json'
import { estimateFeeHistory, estimateFromBlock } from '../src/widget/feeEstimator'
import { formatAge, formatWeiGwei } from '../src/widget/format'
import { toObservation } from '../src/widget/rpc'

describe('shared estimator fixtures', () => {
  for (const [cases, estimate] of [
    [vectors.feeHistory, estimateFeeHistory],
    [vectors.block, estimateFromBlock],
  ] as const) {
    for (const { name, payload, expected, error } of cases) {
      test(name, () => {
        if (error !== undefined) {
          expect(() => estimate(payload)).toThrow(new Error(error))
        }
        else {
          expect(expected).toBeDefined()
          expect(estimate(payload)).toEqual({
            ...expected!,
            feeWei: BigInt(expected!.feeWei),
            nextBaseFeeWei: BigInt(expected!.nextBaseFeeWei),
            blockNumber: BigInt(expected!.blockNumber),
          })
        }
      })
    }
  }
})

describe('shared formatting fixtures', () => {
  for (const { wei, roundUp, expected } of vectors.formatWeiGwei) {
    test(`${wei} wei, roundUp=${roundUp}`, () => {
      expect(formatWeiGwei(BigInt(wei), roundUp)).toBe(expected)
    })
  }
  for (const { nowMs, timestampMs, expected } of vectors.formatAge) {
    test(`age of ${nowMs - timestampMs} ms`, () => {
      const clock = spyOn(Date, 'now').mockReturnValue(nowMs)
      try {
        expect(formatAge(timestampMs)).toBe(expected)
      }
      finally {
        clock.mockRestore()
      }
    })
  }
})

describe('shared observation fixtures', () => {
  for (const { name, payload, expected, error } of vectors.observation.cases) {
    test(name, () => {
      const { nowMs, provider } = vectors.observation
      const clock = spyOn(Date, 'now').mockReturnValue(nowMs)
      try {
        for (const mode of ['http', 'ws'] as const) {
          if (error !== undefined) {
            expect(() => toObservation(payload, provider, mode)).toThrow(new Error(error))
          }
          else {
            expect(expected).toBeDefined()
            const { baseFeeGwei: _, ...observation } = toObservation(payload, provider, mode)
            expect(observation).toEqual({
              ...expected!,
              mode,
              baseFeeWei: BigInt(expected!.baseFeeWei),
              blockNumber: BigInt(expected!.blockNumber),
            })
          }
        }
      }
      finally {
        clock.mockRestore()
      }
    })
  }
})
