import { expect, test } from '@playwright/test'

test('语音叫号只播新呼叫，重连静默，重呼会再播一次', async ({ page, context }) => {
  test.skip(process.env.TABLEFLOW_E2E !== '1', '请先启动完整应用。')
  await page.addInitScript(() => {
    const outputs: string[] = []
    Object.defineProperty(window, 'recordedAnnouncements', { value: outputs })
    window.speechSynthesis.speak = utterance => { outputs.push(utterance.text) }
    window.speechSynthesis.cancel = () => undefined
  })
  const heard = () => page.evaluate(() => Reflect.get(window, 'recordedAnnouncements') as string[])
  let current = 1
  await page.route('**/api/events', route => route.abort())
  await page.addInitScript(() => {
    class StubEventSource extends EventTarget {
      onopen: (() => void) | null = null
      onerror: (() => void) | null = null
      constructor() {
        super()
        Reflect.set(window, 'testEvents', this)
        setTimeout(() => this.onopen?.(), 0)
      }
      close() {}
    }
    Reflect.set(window, 'EventSource', StubEventSource)
  })
  await page.route('**/api/screen', route => route.fulfill({
    json: { calls: [{
      number: 'A009', callId: current, businessDate: '2026-12-18', tableCode: 'A01',
      tableCodes: ['A01'], calledAt: '2026-12-18T10:20:00Z', holdUntil: '2030-01-01T00:00:00Z',
    }], waitingCounts: { A: 0, B: 0, C: 0, D: 0 }, serverTime: new Date().toISOString() },
  }))
  const changed = () => page.evaluate(() => Reflect.get(window, 'testEvents').dispatchEvent(new Event('changed')))

  await page.goto('/screen')
  await expect(page.locator('.callboard-number')).toHaveText('A009')
  await page.getByRole('button', { name: '开启语音' }).click()
  expect(await heard()).toEqual(['语音叫号已开启。'])
  current++
  await changed()
  await expect.poll(heard).toHaveLength(2)

  await context.setOffline(true)
  await page.evaluate(() => window.dispatchEvent(new Event('offline')))
  current++
  await context.setOffline(false)
  const refreshed = page.waitForResponse(response => response.url().endsWith('/api/screen'))
  await page.evaluate(() => window.dispatchEvent(new Event('online')))
  await refreshed
  await expect(page.getByText('实时更新')).toBeVisible()
  expect(await heard()).toHaveLength(2)
  current++
  await changed()
  await expect.poll(heard).toHaveLength(3)
})
