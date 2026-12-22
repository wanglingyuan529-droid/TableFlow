import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'

test('演示场景可恢复，模拟时钟和客流实时更新', async ({ page, request }) => {
  test.skip(process.env.TABLEFLOW_E2E_DEMO !== '1', '需要以独立的演示数据库启动应用。')
  const confirmReset = async () => {
    await page.getByRole('button', { name: '确认重置演示', exact: true }).click()
    await expect(page.getByRole('dialog')).not.toBeVisible()
  }
  const resetByApi = async () => {
    const response = await request.post('/api/staff/demo/reset', {
      headers: { 'Idempotency-Key': randomUUID() }, data: { confirm: 'RESET_DEMO', scenario: 'classroom' },
    })
    expect(response.status()).toBe(200)
  }

  try {
    await page.goto('/demo')
    await expect(page.getByRole('heading', { name: '模拟营业' })).toBeVisible()
    await expect(page.getByRole('button', { name: '载入答辩主线' })).toBeVisible()
    await page.getByRole('radio', { name: /^晚餐高峰/ }).check()
    await page.getByRole('button', { name: '载入晚餐高峰' }).click()
    await confirmReset()
    const clock = page.locator('.demo-clock-value')
    await expect(clock).toHaveText('18:20:00')
    await page.getByRole('button', { name: '推进 15 分钟' }).click()
    await expect(clock).toHaveText('18:35:00')
    await page.getByRole('button', { name: '×60', exact: true }).click()
    await expect(page.getByRole('button', { name: '×60', exact: true })).toHaveAttribute('aria-pressed', 'true')
    await page.getByRole('button', { name: '开始模拟', exact: true }).click()
    await expect(clock).not.toHaveText('18:35:00')
    await page.getByRole('button', { name: '暂停', exact: true }).click()
    await expect(page.getByRole('button', { name: '开始模拟', exact: true })).toBeVisible()
    const paused = await clock.innerText()
    const server = await request.get('/api/staff/demo')
    expect(server.headers()['x-tableflow-clock-rate']).toBe('0')
    await page.getByRole('button', { name: '生成 5 组', exact: true }).click()
    await expect(page.getByText('已生成 5 组候位顾客。')).toBeVisible()
    await expect(clock).toHaveText(paused)

    await page.getByRole('radio', { name: /^答辩主线/ }).check()
    await page.getByRole('button', { name: '载入答辩主线' }).click()
    await confirmReset()
    await expect(clock).toHaveText('18:20:00')
    await page.getByRole('link', { name: '返回迎宾工作台' }).click()
    await expect(page.getByRole('heading', { name: '迎宾工作台' })).toBeVisible()
    await expect(page.getByText(/课堂演示/)).toBeVisible()
    await expect(page.getByRole('button', { name: /C02.*待清台/ })).toBeVisible()
    const issued = await request.post('/api/tickets', {
      headers: { 'Idempotency-Key': randomUUID() }, data: { partySize: 5 },
    })
    expect(issued.status()).toBe(201)
    expect((await issued.json()).ticket.number).toBe('C006')
    await expect(page.locator('.queue-panel button').filter({ hasText: 'C006' })).toBeVisible()
  } finally {
    await resetByApi()
  }
})
