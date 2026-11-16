import { afterEach, describe, expect, spyOn, test } from 'bun:test'
import { toObservation } from '../src/widget/rpc'

const now = 1794835200000
const provider = { name: 'test', url: 'https://rpc.test' }
function block(timestampMs: number) {
  return { number: '0xa', baseFeePerGas: '0x64', timestamp: `0x${BigInt(timestampMs / 1000).toString(16)}` }
}
let clock: ReturnType<typeof spyOn> | undefined

afterEach(() => clock?.mockRestore())

describe('block timestamp validation', () => {
  test('explains an ahead-of-clock block and accepts it after clock synchronization', () => {
    clock = spyOn(Date, 'now').mockReturnValue(now - 60000)
    for (const mode of ['ws', 'http'] as const)
      expect(() => toObservation(block(now), provider, mode)).toThrow('Block ahead of local clock; check system time')
    clock.mockReturnValue(now)
    expect(toObservation(block(now), provider, 'http')).toMatchObject({ timestampMs: now, receivedAtMs: now })
  })

  test('keeps the existing future tolerance and rejects unsafe timestamps', () => {
    clock = spyOn(Date, 'now').mockReturnValue(now)
    expect(toObservation(block(now + 15000), provider, 'ws').timestampMs).toBe(now + 15000)
    expect(() => toObservation(block(now + 16000), provider, 'ws')).toThrow('check system time')
    expect(() => toObservation({ ...block(now), timestamp: '0xffffffffffffffff' }, provider, 'ws')).toThrow('Invalid block timestamp')
  })
})
